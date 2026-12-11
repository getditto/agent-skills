import com.ditto.kotlin.Ditto
import com.ditto.kotlin.DittoException.AuthenticationFailureCode
import com.ditto.kotlin.DittoAuthenticationProvider
import com.ditto.kotlin.DittoConfig
import com.ditto.kotlin.DittoException
import com.ditto.kotlin.DittoFactory
import com.ditto.kotlin.DittoSyncSubscription
import com.ditto.kotlin.DittoSyncSubscriptionPriority
import com.ditto.kotlin.DittoTransaction
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class SDK53Test {
    @TempDir lateinit var directory: File
    private val databaseId get() = System.getenv("DITTO_DATABASE_ID") ?: "test-database"

    private fun open(): Ditto = DittoFactory.create(DittoConfig(
        databaseId = databaseId,
        connect = DittoConfig.Connect.SmallPeersOnly(),
        persistenceDirectory = directory.absolutePath,
    )).also {
        it.setOfflineOnlyLicenseToken(System.getenv("DITTO_OFFLINE_LICENSE") ?: error("License required"))
    }

    private fun openServer(port: Int): Ditto = DittoFactory.create(DittoConfig(
        // Server mode requires a UUID even when no DITTO_DATABASE_ID override is set.
        databaseId = System.getenv("DITTO_DATABASE_ID")
            ?: "00000000-1111-2222-3333-444444444444",
        connect = DittoConfig.Connect.Server("http://127.0.0.1:$port"),
        persistenceDirectory = directory.absolutePath,
    ))

    private suspend fun loginFailure(pending: Deferred<String?>): DittoException.AuthenticationException =
        try {
            pending.await()
            fail("Expected authentication to fail")
        } catch (error: DittoException.AuthenticationException) {
            error
        }

    @Test fun subscriptionPrioritiesDefaultInspectCancelAndReplace() {
        open().use { ditto ->
            val handles = mutableListOf<DittoSyncSubscription>()
            try {
                val query = "SELECT * FROM cars WHERE mileage > :minimum"
                val arguments = mapOf("minimum" to 100)
                val default = ditto.sync.registerSubscription(query, arguments)
                handles += default
                assertEquals(DittoSyncSubscriptionPriority.Normal, default.priority)

                for (priority in listOf(
                    DittoSyncSubscriptionPriority.High,
                    DittoSyncSubscriptionPriority.Normal,
                    DittoSyncSubscriptionPriority.Low,
                    DittoSyncSubscriptionPriority.Bulk,
                )) {
                    val subscription = ditto.sync.registerSubscription(query, arguments) {
                        this.priority = priority
                    }
                    handles += subscription
                    assertEquals(priority, subscription.priority)
                    assertTrue(ditto.sync.subscriptions.any { it.priority == priority })
                }

                val old = handles.first { it.priority == DittoSyncSubscriptionPriority.High }
                old.close()
                assertTrue(old.isClosed)
                assertFalse(ditto.sync.subscriptions.contains(old))

                // Changing priority means closing the old registration and retaining its replacement.
                val replacement = ditto.sync.registerSubscription(query, arguments) {
                    priority = DittoSyncSubscriptionPriority.Low
                }
                handles += replacement
                assertEquals(DittoSyncSubscriptionPriority.Low, replacement.priority)
                assertTrue(ditto.sync.subscriptions.contains(replacement))
            } finally {
                handles.forEach { it.close() }
            }
        }
    }

    @Test fun localAttachmentAvailabilityDoesNotStartFetch() = runBlocking {
        val payload = File(directory, "payload.bin").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        open().use { ditto ->
            ditto.store.newAttachment(payload.absolutePath, mapOf("name" to "payload")).use { attachment ->
                ditto.store.execute(
                    "INSERT INTO COLLECTION files (payload ATTACHMENT) VALUES (:document)",
                    mapOf("document" to mapOf("_id" to "one", "payload" to attachment)),
                )
            }
            ditto.store.executeRaw(
                "SELECT * FROM COLLECTION files (payload ATTACHMENT) WHERE _id = 'one'"
            ).use { result ->
                val token = assertNotNull(result.items.single().value["payload"].attachmentTokenOrNull)
                assertTrue(ditto.store.isAttachmentAvailableLocally(token))
                assertTrue(ditto.store.attachmentFetchers.isEmpty(), "availability check started a fetch")
            }
        }
    }

    @Test fun executeSuspendsInvocationWhileWriteTransactionIsOpen() = runBlocking {
        open().use { ditto ->
            val started = kotlinx.coroutines.CompletableDeferred<Unit>()
            val release = kotlinx.coroutines.CompletableDeferred<Unit>()
            val watchdog = Executors.newSingleThreadScheduledExecutor()
            watchdog.schedule({ release.complete(Unit) }, 5, TimeUnit.SECONDS)
            val transaction = async(Dispatchers.Default) {
                ditto.store.transaction {
                    started.complete(Unit)
                    release.await()
                    DittoTransaction.Result.Commit(Unit)
                }
            }
            var pending: Deferred<Unit>? = null
            try {
                withTimeout(10_000) { started.await() }
                pending = async(start = CoroutineStart.UNDISPATCHED) {
                    ditto.store.execute("INSERT INTO cars DOCUMENTS ({'_id':'nonblocking'})")
                }
                assertFalse(pending.isCompleted,
                    "execute did not suspend at the store lock; it blocked until the watchdog released the transaction")
            } finally {
                release.complete(Unit)
                pending?.await()
                withTimeout(10_000) { transaction.await() }
                watchdog.shutdownNow()
            }
        }
    }

    @Test fun loginSuspendsInvocationAndClassifiesRejectedCredentials() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(isDaemon = true, name = "kotlin-sdk-53-auth-server") {
            // Login first obtains a peer-key challenge, then submits the signed challenge.
            var requestCount = 0
            while (requestCount < 2 && !server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (error: SocketException) {
                    if (server.isClosed) break else throw error
                }
                socket.use {
                    val reader = socket.getInputStream().bufferedReader()
                    val requestLine = reader.readLine()
                    var contentLength = 0
                    while (true) {
                        val header = reader.readLine()
                        if (header.isEmpty()) break
                        if (header.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLength = header.substringAfter(':').trim().toInt()
                        }
                    }
                    // Drain the POST body before closing: unread request bytes can reset the
                    // connection and truncate an otherwise valid response on some platforms.
                    val requestBody = CharArray(contentLength)
                    var offset = 0
                    while (offset < contentLength) {
                        val read = reader.read(requestBody, offset, contentLength - offset)
                        if (read < 0) break
                        offset += read
                    }
                    val isChallenge = requestLine.contains("/_ditto/auth/challenge")
                    if (!isChallenge) Thread.sleep(500)
                    val body = if (isChallenge) {
                        """{"token":"eyJ0eXAiOiJKV1QiLCJhbGciOiJFUzI1NiJ9.eyJkaXR0b192ZXIiOiIxIiwiaXNzIjoiMSIsImF1ZCI6WyJjaGFsbGVuZ2UiXSwibmJmIjowLCJleHAiOjQxMDI0NDQ4MDAsIm5fYjY0IjoiQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQT0ifQ.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"}"""
                    } else {
                        """{"result":"failure","reason":"InvalidCredentials","description":"rejected","clientInfo":{"reason":"expired"}}"""
                    }
                    val status = if (isChallenge) "200 OK" else "401 Test Response"
                    val response = "HTTP/1.1 $status\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
                    socket.getOutputStream().write(response.toByteArray())
                    socket.getOutputStream().flush()
                }
                requestCount++
            }
        }
        openServer(server.localPort).use { ditto ->
            supervisorScope {
                val auth = assertNotNull(ditto.auth)
                val pending = async(start = CoroutineStart.UNDISPATCHED) {
                    auth.login("invalid-test-token", DittoAuthenticationProvider.development())
                }
                try {
                    assertFalse(pending.isCompleted,
                        "login did not suspend while awaiting the delayed loopback response")
                    val error = withTimeout(10_000) { loginFailure(pending) }
                    assertEquals(AuthenticationFailureCode.CredentialsRejected, error.failureCode)
                    assertTrue(error.clientInfoJson?.contains("expired") == true)
                } finally {
                    pending.cancel()
                    server.close()
                    serverThread.join(5_000)
                }
            }
        }
    }

    @Test fun unreachableLoginIsRetryableAndNonLoginAuthErrorsAreUnclassified() = runBlocking {
        openServer(1).use { ditto ->
            val missing = assertFailsWith<DittoException.AuthenticationException> { ditto.sync.start() }
            assertNull(missing.failureCode)
            assertNull(missing.clientInfoJson)

            supervisorScope {
                val auth = assertNotNull(ditto.auth)
                val pending = async {
                    auth.login("invalid-test-token", DittoAuthenticationProvider.development())
                }
                val error = withTimeout(10_000) { loginFailure(pending) }
                assertEquals(AuthenticationFailureCode.RetryableOrUnknown, error.failureCode)
                assertNull(error.clientInfoJson)
            }
        }
    }
}

package samples;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoAttachment;
import com.ditto.java.DittoAttachmentFetchResult;
import com.ditto.java.DittoAttachmentToken;
import com.ditto.java.DittoException;
import com.ditto.java.DittoQueryResultItem;
import com.ditto.java.DittoStore;
import com.ditto.java.DittoStoreObserver;
import com.ditto.java.DittoSyncSubscription;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Executed samples for skills/java-sdk/references/attachments.md. */
class AttachmentSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    // snippet:start java-attachments-create
    /** Stores a file as an attachment and references it from a new photos document. */
    static CompletionStage<Void> savePhoto(DittoStore store, String id, Path file) {
        DittoCborSerializable.Dictionary metadata = DittoCborSerializable.buildDictionary()
            .put("name", file.getFileName().toString())   // metadata values are strings
            .put("contentType", "image/jpeg")
            .build();
        // newAttachment copies the file into Ditto's store; the original can be deleted after.
        return store.newAttachment(file.toString(), metadata)
            .thenCompose(attachment -> store.execute(
                // Declare the ATTACHMENT type on every statement that writes the field.
                // Leaving it out does not fail, so the mistake is silent.
                "INSERT INTO COLLECTION photos (image ATTACHMENT) DOCUMENTS (:photo)",
                DittoCborSerializable.buildDictionary()
                    .put("photo", DittoCborSerializable.buildDictionary()
                        .put("_id", id)
                        .put("image", attachment)          // put(String, DittoAttachment)
                        .build())
                    .build())
                .whenComplete((ok, err) -> {
                    try {
                        attachment.close();                // release the native attachment handle
                    } catch (java.io.IOException ignored) {
                        // already closed
                    }
                }));
    }
    // snippet:end java-attachments-create

    // snippet:start java-attachments-create-stream
    static CompletionStage<DittoAttachment> fromUpload(DittoStore store, InputStream upload, String name) {
        // InputStream overload: for request bodies and other data that is not a file.
        // Ditto reads the stream to the end; close it yourself afterwards.
        return store.newAttachment(upload,
            DittoCborSerializable.buildDictionary().put("name", name).build());
    }
    // snippet:end java-attachments-create-stream

    // snippet:start java-attachments-fetch
    /** Downloads (or reads locally) the attachment referenced by photos/{id}.image. */
    static CompletionStage<byte[]> loadPhoto(DittoStore store, String id) {
        return store.execute(
                "SELECT * FROM COLLECTION photos (image ATTACHMENT) WHERE _id = :id",
                DittoCborSerializable.buildDictionary().put("id", id).build(),
                result -> result.getItems().get(0).getValue().get("image").asAttachmentToken())
            .thenCompose(token -> store.fetchAttachment(token, (downloaded, total) -> {
                // Called on a Ditto thread as chunks arrive from peers. Not called when the
                // attachment is already complete locally. Return a stage; keep it cheap.
                System.out.printf("%s: %d / %d bytes%n", token.getId(), downloaded.toLongData(), total.toLongData());
                return CompletableFuture.completedFuture(null);
            }))
            .thenApply(fetched -> {
                if (fetched instanceof DittoAttachmentFetchResult.Completed completed) {
                    try (DittoAttachment attachment = completed.getAttachment()) {
                        return attachment.getData();    // or getInputStream() / copyToPath(path)
                    } catch (java.io.IOException e) {   // DittoAttachment is Closeable
                        throw new java.io.UncheckedIOException(e);
                    }
                }
                // Deleted: the blob was garbage-collected on every peer that could serve it.
                throw new IllegalStateException("attachment for " + id + " no longer exists");
            });
    }
    // snippet:end java-attachments-fetch

    // snippet:start java-attachments-update
    /** Attachments are immutable: point the document at a new one. */
    static CompletionStage<Void> replacePhoto(DittoStore store, String id, DittoAttachment replacement) {
        return store.execute(
            "UPDATE COLLECTION photos (image ATTACHMENT) SET image = :image WHERE _id = :id",
            DittoCborSerializable.buildDictionary()
                .put("image", replacement)
                .put("id", id)
                .build());
        // The old blob is garbage-collected once no document references it.
    }
    // snippet:end java-attachments-update

    @Test
    void localRoundTrip() throws Exception {
        DittoStore store = dittos.open().getStore();
        Path dir = TestDitto.freshDir().toPath();
        Files.createDirectories(dir);
        Path file = dir.resolve("car.jpg");
        byte[] bytes = new byte[64 * 1024];
        new Random(7).nextBytes(bytes);
        Files.write(file, bytes);

        TestDitto.await(savePhoto(store, "p1", file));
        assertArrayEquals(bytes, TestDitto.await(loadPhoto(store, "p1")));

        try (DittoAttachment fromStream = fromStreamHelper(store)) {
            assertEquals(5L, fromStream.getLength().toLongData());
            System.out.println("probe: DittoULong toString -> " + fromStream.getLength());
            assertEquals("hello.txt", fromStream.getMetadata().get("name").asString());
            System.out.println("probe: attachment id " + fromStream.getId().length() + " chars, length=" + fromStream.getLength());

            TestDitto.await(savePhoto(store, "p9", file));
            TestDitto.await(replacePhoto(store, "p9", fromStream));
            assertArrayEquals("hello".getBytes(), TestDitto.await(loadPhoto(store, "p9")));

            DittoCborSerializable.Dictionary doc = TestDitto.await(store.execute(
                "SELECT * FROM COLLECTION photos (image ATTACHMENT) WHERE _id = 'p1'",
                r -> r.getItems().get(0).getValue()));
            System.out.println("probe: token field JSON -> " + TestDitto.await(store.execute("SELECT image FROM COLLECTION photos (image ATTACHMENT) WHERE _id = 'p1'", r -> r.getItems().get(0).getJsonString())));
            DittoAttachmentToken token = doc.get("image").asAttachmentToken();
            assertEquals("car.jpg", token.getMetadata().get("name").asString());
            assertEquals(bytes.length, token.getLength().toLongData());

            DittoCborSerializable.Dictionary plain = TestDitto.await(store.execute(
                "SELECT * FROM photos WHERE _id = 'p1'", r -> r.getItems().get(0).getValue()));
            boolean plainHasToken = plain.get("image").asAttachmentTokenOrNull() != null;
            System.out.println("probe: plain SELECT image asAttachmentTokenOrNull -> " + plainHasToken);
            assertTrue(plainHasToken);

            Exception missingErr = assertThrows(Exception.class,
                () -> TestDitto.await(store.newAttachment(dir.resolve("missing.jpg").toString())));
            Throwable missingCause = missingErr.getCause() != null ? missingErr.getCause() : missingErr;
            System.out.println("probe: newAttachment(missing path) -> " + missingCause.getClass().getName() + ": " + missingCause.getMessage());
            assertInstanceOf(DittoException.class, missingCause);

            TestDitto.await(store.execute("INSERT INTO photos DOCUMENTS (:p)",
                DittoCborSerializable.buildDictionary().put("p", DittoCborSerializable.buildDictionary()
                    .put("_id", "p2").put("image", fromStream).build()).build()));
            System.out.println("probe: INSERT attachment without ATTACHMENT type -> ok");
        }
    }

    private static DittoAttachment fromStreamHelper(DittoStore store) throws Exception {
        try (InputStream upload = new ByteArrayInputStream("hello".getBytes())) {
            return TestDitto.await(fromUpload(store, upload, "hello.txt"));
        }
    }

    private Ditto[] connectedPair() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        Ditto server = dittos.open();
        server.updateTransportConfig(config -> {
            config.peerToPeer().lan().isEnabled(false);
            config.peerToPeer().bluetoothLe().isEnabled(false);
            config.listen().tcp().isEnabled(true).interfaceIp("127.0.0.1").port(port);
        });
        Ditto client = dittos.open();
        client.updateTransportConfig(config -> {
            config.peerToPeer().lan().isEnabled(false);
            config.peerToPeer().bluetoothLe().isEnabled(false);
            config.connect().addTcpServers("127.0.0.1:" + port);
        });
        server.getSync().start();
        client.getSync().start();
        return new Ditto[] {server, client};
    }

    @Test
    void remoteFetchWithProgress() throws Exception {
        Ditto[] pair = connectedPair();
        Ditto server = pair[0];
        Ditto client = pair[1];

        Path dir = TestDitto.freshDir().toPath();
        Files.createDirectories(dir);
        Path file = dir.resolve("big.bin");
        byte[] bytes = new byte[4 * 1024 * 1024];
        new Random(3).nextBytes(bytes);
        Files.write(file, bytes);
        TestDitto.await(savePhoto(server.getStore(), "remote", file));

        List<String> progress = new CopyOnWriteArrayList<>();
        AtomicReference<String> progressThread = new AtomicReference<>();
        AtomicReference<DittoAttachmentToken> seen = new AtomicReference<>();
        // snippet:start java-attachments-sync
        // Documents sync through subscriptions; the attachment blob does NOT. A peer that
        // sees the token downloads the blob only when something calls fetchAttachment.
        DittoSyncSubscription photos = client.getSync().registerSubscription(
            "SELECT * FROM COLLECTION photos (image ATTACHMENT)");
        DittoStoreObserver tokens = client.getStore().registerObserver(
            "SELECT * FROM COLLECTION photos (image ATTACHMENT)",
            result -> {
                for (DittoQueryResultItem item : result.getItems()) {
                    DittoAttachmentToken token = item.getValue().get("image").asAttachmentTokenOrNull();
                    if (token != null) seen.compareAndSet(null, token);  // fetch outside the callback
                }
            });
        // snippet:end java-attachments-sync
        try {
            long deadline = System.currentTimeMillis() + 30_000;
            while (seen.get() == null && System.currentTimeMillis() < deadline) Thread.sleep(50);
            assertNotNull(seen.get(), "document did not sync");

            DittoAttachmentFetchResult result = client.getStore().fetchAttachment(seen.get(), (downloaded, total) -> {
                progressThread.compareAndSet(null, Thread.currentThread().getName());
                progress.add(downloaded.toLongData() + "/" + total.toLongData());
                return CompletableFuture.completedFuture(null);
            }).toCompletableFuture().get(60, TimeUnit.SECONDS);
            try (DittoAttachment attachment = result.asCompleted().getAttachment()) {
                assertArrayEquals(bytes, attachment.getData());
                Path out = dir.resolve("copy.bin");
                attachment.copyToPath(out.toString());
                assertEquals(bytes.length, Files.size(out));
            }
            System.out.println("probe: remote fetch progress callbacks=" + progress.size() + " all=" + progress
                + " thread=" + progressThread.get()
                + " fetchersAfter=" + client.getStore().getAttachmentFetchers().size());

        } finally {
            tokens.close();
            photos.close();
        }
    }

    @Test
    void cancelFetch() throws Exception {
        Ditto[] pair = connectedPair();
        Ditto server = pair[0];
        Ditto client = pair[1];
        Path dir = TestDitto.freshDir().toPath();
        Files.createDirectories(dir);
        Path file = dir.resolve("x.bin");
        Files.write(file, new byte[1024]);
        TestDitto.await(savePhoto(server.getStore(), "gone", file));

        DittoSyncSubscription sub = client.getSync().registerSubscription("SELECT * FROM COLLECTION photos (image ATTACHMENT)");
        DittoAttachmentToken token = null;
        long deadline = System.currentTimeMillis() + 30_000;
        while (token == null && System.currentTimeMillis() < deadline) {
            token = TestDitto.await(client.getStore().execute("SELECT * FROM COLLECTION photos (image ATTACHMENT)",
                r -> r.getItems().isEmpty() ? null : r.getItems().get(0).getValue().get("image").asAttachmentTokenOrNull()));
            Thread.sleep(50);
        }
        assertNotNull(token);
        server.getSync().stop();
        Thread.sleep(300);

        // snippet:start java-attachments-cancel
        // A fetch stays active until it completes, the attachment is deleted, or Ditto
        // closes. Cancel the returned future to stop waiting for an unreachable peer.
        CompletableFuture<DittoAttachmentFetchResult> fetch =
            client.getStore().fetchAttachment(token).toCompletableFuture();
        try {
            fetch.get(5, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException notYet) {
            fetch.cancel(true);
        }
        // snippet:end java-attachments-cancel
        // The server stopped syncing, so the fetch cannot complete: the cancel must have run.
        assertTrue(fetch.isCancelled(), "cancelling the returned future cancels the fetch");
        // fetchAttachment fetches are not listed by getAttachmentFetchers() (executed).
        assertEquals(0, client.getStore().getAttachmentFetchers().size());
        Thread.sleep(300);
        assertEquals(0, client.getStore().getAttachmentFetchers().size());
        sub.close();
    }

    @Test
    void notAToken() throws Exception {
        DittoStore store = dittos.open().getStore();
        store.execute("INSERT INTO photos DOCUMENTS ({'_id': 'n', 'image': 'nope'})").toCompletableFuture().get(10, TimeUnit.SECONDS);
        DittoCborSerializable.Dictionary doc = TestDitto.await(store.execute("SELECT * FROM photos",
            r -> r.getItems().get(0).getValue()));
        DittoException e = assertThrows(DittoException.class, () -> doc.get("image").asAttachmentToken());
        System.out.println("probe: asAttachmentToken on string -> " + e.getClass().getName() + ": " + e.getMessage());
    }
}

package probes;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static probes.TestDitto.await;

import com.ditto.java.Ditto;
import com.ditto.java.DittoDataStream;
import com.ditto.java.DittoDataStreamAcceptor;
import com.ditto.java.DittoDataStreamAcceptorCandidate;
import com.ditto.java.DittoDataStreamCandidate;
import com.ditto.java.DittoDataStreamConnectOptions;
import com.ditto.java.DittoDataStreamReliability;
import com.ditto.java.DittoDataStreamSendStatus;
import com.ditto.java.DittoDataStreamStatus;
import com.ditto.java.DittoException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Executed evidence for skills/java-sdk/references/data-streams.md (5.4.0+).
 *
 * Two Ditto peers run in this JVM: {@code server} listens on a TCP loopback port and
 * {@code client} connects to it, with LAN and Bluetooth off so the only link is the one
 * under test. No NGN environment variable is set: on 5.4 Data Streams are on by default.
 */
class DataStreamsTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    private record Pair(Ditto server, Ditto client) {
        String serverKey() { return server.getPresence().getGraph().getLocalPeer().getPeerKey(); }
        String clientKey() { return client.getPresence().getGraph().getLocalPeer().getPeerKey(); }
    }

    private Pair connectedPair() throws Exception {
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
        Pair pair = new Pair(server, client);
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            boolean serverSees = server.getPresence().getGraph().getRemotePeers().stream()
                .anyMatch(p -> p.getPeerKey().equals(pair.clientKey()));
            boolean clientSees = client.getPresence().getGraph().getRemotePeers().stream()
                .anyMatch(p -> p.getPeerKey().equals(pair.serverKey()));
            if (serverSees && clientSees) return pair;
            Thread.sleep(100);
        }
        throw new AssertionError("peers did not see each other over TCP loopback");
    }

    /** Presence does not prove the remote topic is bound yet: retry a failed connect. */
    private static <T> T connectWithRetry(Ditto client, String peer, String topic,
                                          DittoDataStreamConnectOptions options,
                                          com.ditto.java.DittoDataStreamCandidateHandler<T> handler) throws Exception {
        Exception last = null;
        for (int attempt = 1; attempt <= 5; attempt++) {
            try {
                return client.getDataStreams().connect(peer, topic, options, handler)
                    .toCompletableFuture().get(20, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                last = e;
                Thread.sleep(200L * attempt);
            }
        }
        throw last;
    }

    @Test
    void reliableRoundTripBothWays() throws Exception {
        Pair pair = connectedPair();
        BlockingQueue<String> atServer = new LinkedBlockingQueue<>();
        BlockingQueue<String> receiveThreads = new LinkedBlockingQueue<>();
        AtomicReference<DittoDataStream> serverStream = new AtomicReference<>();

        try (DittoDataStreamAcceptor acceptor = pair.server().getDataStreams().bindTopic("telemetry", candidate -> {
            // Open inside the callback; the stream outlives the candidate.
            serverStream.set(candidate.open(null, inbound -> {
                receiveThreads.add(Thread.currentThread().getName());
                atServer.add(new String(inbound.getPayload(), StandardCharsets.UTF_8));
            }));
        })) {
            assertEquals("telemetry", acceptor.getTopic());
            assertEquals(DittoDataStreamReliability.RELIABLE, acceptor.getReliability());

            BlockingQueue<String> atClient = new LinkedBlockingQueue<>();
            DittoDataStream stream = connectWithRetry(pair.client(), pair.serverKey(), "telemetry",
                new DittoDataStreamConnectOptions.Builder().build(),
                candidate -> candidate.open(inbound -> atClient.add(new String(inbound.getPayload(), StandardCharsets.UTF_8))));

            System.out.println("probe: maxSendSize -> " + stream.getMaxSendSize() + " topic=" + stream.getTopic());
            DittoDataStreamSendStatus status = await(stream.send("hello".getBytes(StandardCharsets.UTF_8)));
            System.out.println("probe: send() completes with -> " + status);
            assertEquals(DittoDataStreamSendStatus.SENT, status);
            assertEquals("hello", atServer.poll(10, TimeUnit.SECONDS));

            stream.sendAndForget("fire".getBytes(StandardCharsets.UTF_8));
            assertEquals("fire", atServer.poll(10, TimeUnit.SECONDS));

            assertNotNull(serverStream.get());
            assertEquals(DittoDataStreamSendStatus.SENT, await(serverStream.get().send("pong".getBytes(StandardCharsets.UTF_8))));
            assertEquals("pong", atClient.poll(10, TimeUnit.SECONDS));

            String thread = receiveThreads.poll(1, TimeUnit.SECONDS);
            System.out.println("probe: receive callback thread -> " + thread);

            // Monitoring send: observe the status, operation closed after the stage completes.
            DittoDataStreamSendStatus observed = await(stream.send("monitored".getBytes(StandardCharsets.UTF_8),
                operation -> operation.getStatus() == DittoDataStreamSendStatus.PENDING
                    ? operation.awaitStatusChange()
                    : CompletableFuture.completedFuture(operation.getStatus())));
            System.out.println("probe: monitored send status -> " + observed);
            assertEquals("monitored", atServer.poll(10, TimeUnit.SECONDS));

            DittoDataStreamStatus closed = await(stream.closeSync());
            assertEquals(DittoDataStreamStatus.CLOSED_BY_LOCAL, closed);
            DittoDataStreamStatus remote = await(serverStream.get().waitUntilClosed());
            System.out.println("probe: remote side after closeSync -> " + remote);
            assertEquals(DittoDataStreamStatus.CLOSED_BY_REMOTE, remote);
        }
    }

    @Test
    void argumentsTravelBothWays() throws Exception {
        Pair pair = connectedPair();
        AtomicReference<byte[]> requestArgs = new AtomicReference<>();
        try (DittoDataStreamAcceptor acceptor = pair.server().getDataStreams().bindTopic("args", candidate -> {
            requestArgs.set(candidate.getArguments());
            candidate.open("reply".getBytes(StandardCharsets.UTF_8));
        })) {
            byte[] reply = connectWithRetry(pair.client(), pair.serverKey(), "args",
                new DittoDataStreamConnectOptions.Builder().arguments("request".getBytes(StandardCharsets.UTF_8)).build(),
                candidate -> {
                    byte[] arguments = candidate.getArguments();
                    candidate.open().close();
                    return arguments;
                });
            assertArrayEquals("request".getBytes(StandardCharsets.UTF_8), requestArgs.get());
            assertArrayEquals("reply".getBytes(StandardCharsets.UTF_8), reply);
            assertNotNull(acceptor);
        }
    }

    @Test
    void acceptorSideArgumentsAreNullWhenNoneSent() throws Exception {
        Pair pair = connectedPair();
        AtomicReference<Object> seen = new AtomicReference<>("unset");
        try (DittoDataStreamAcceptor acceptor = pair.server().getDataStreams().bindTopic("noargs", candidate -> {
            try {
                seen.set(candidate.getArguments());
            } catch (Exception e) {
                seen.set(e);
            }
            candidate.open((byte[]) null);
        })) {
            connectWithRetry(pair.client(), pair.serverKey(), "noargs",
                new DittoDataStreamConnectOptions.Builder().build(), candidate -> candidate.open());
            System.out.println("probe: acceptor getArguments() with none sent -> " + seen.get());
            assertNull(seen.get());
            assertNotNull(acceptor);
        }
    }

    @Test
    void reliabilityMismatchIsRejected() throws Exception {
        Pair pair = connectedPair();
        try (DittoDataStreamAcceptor acceptor = pair.server().getDataStreams().bindTopic("unrel",
            DittoDataStreamReliability.UNRELIABLE, candidate -> candidate.open((byte[]) null))) {
            DittoException.DataStreamsException cause = null;
            for (int attempt = 1; attempt <= 5; attempt++) {
                ExecutionException e = assertThrows(ExecutionException.class, () -> pair.client().getDataStreams()
                    .connect(pair.serverKey(), "unrel", new DittoDataStreamConnectOptions.Builder().build(), DittoDataStreamCandidate::open)
                    .toCompletableFuture().get(20, TimeUnit.SECONDS));
                cause = assertInstanceOf(DittoException.DataStreamsException.class, e.getCause());
                if (cause.getConnectionReason() != DittoException.DataStreamsConnectionErrorReason.PEER_NOT_FOUND) break;
                Thread.sleep(200L * attempt);
            }
            System.out.println("probe: reliability mismatch -> " + cause.getConnectionReason() + ": " + cause.getMessage());
            assertEquals(DittoException.DataStreamsConnectionErrorReason.CONNECTION_REJECTED, cause.getConnectionReason());
            assertNotNull(acceptor);
        }
    }

    @Test
    void invalidAndDuplicateTopics() throws Exception {
        Ditto ditto = dittos.open();
        ditto.getSync().start();
        DittoException invalid = assertThrows(DittoException.class,
            () -> ditto.getDataStreams().bindTopic("no-dashes-allowed", c -> c.open((byte[]) null)));
        System.out.println("probe: invalid topic -> " + invalid.getClass().getName() + " "
            + (invalid instanceof DittoException.DataStreamsException d ? d.getBindReason() : "") + ": " + invalid.getMessage());
        try (DittoDataStreamAcceptor first = ditto.getDataStreams().bindTopic("dup", c -> c.open((byte[]) null))) {
            DittoException dup = assertThrows(DittoException.class,
                () -> ditto.getDataStreams().bindTopic("dup", c -> c.open((byte[]) null)));
            System.out.println("probe: second bind -> " + (dup instanceof DittoException.DataStreamsException d ? d.getBindReason() : dup.getClass()) + ": " + dup.getMessage());
            assertNotNull(first);
        }
        // Closing the acceptor releases the topic.
        ditto.getDataStreams().bindTopic("dup", c -> c.open((byte[]) null)).close();
    }

    @Test
    void connectToUnknownPeerFails() throws Exception {
        Ditto ditto = dittos.open();
        ditto.getSync().start();
        ExecutionException e = assertThrows(ExecutionException.class, () -> ditto.getDataStreams()
            .connect("pkAocCgkMNOTAREALPEERKEY", "telemetry", new DittoDataStreamConnectOptions.Builder().timeoutMs(2000).build(),
                DittoDataStreamCandidate::open)
            .toCompletableFuture().get(20, TimeUnit.SECONDS));
        System.out.println("probe: unknown peer -> " + e.getCause().getClass().getName() + " "
            + (e.getCause() instanceof DittoException.DataStreamsException d ? d.getConnectionReason() : "") + ": " + e.getCause().getMessage());
    }

    @Test
    void borrowedCandidateIsUnusableAfterCallbackButTakenOneWorks() throws Exception {
        Pair pair = connectedPair();
        AtomicReference<DittoDataStreamAcceptorCandidate> borrowed = new AtomicReference<>();
        BlockingQueue<DittoDataStreamAcceptorCandidate> taken = new LinkedBlockingQueue<>();
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        try (DittoDataStreamAcceptor first = pair.server().getDataStreams().bindTopic("borrow", borrowed::set);
             DittoDataStreamAcceptor second = pair.server().getDataStreams().bindTopic("taken", c -> taken.add(c.take()))) {
            // The borrowed candidate is closed when the callback returns without opening.
            ExecutionException rejected = assertThrows(ExecutionException.class, () -> connectWithRetryOnce(pair, "borrow"));
            System.out.println("probe: connect to a callback that neither opened nor took -> "
                + (rejected.getCause() instanceof DittoException.DataStreamsException d ? d.getConnectionReason() : rejected.getCause()));
            DittoException.DataStreamsException afterCallback = assertThrows(
                DittoException.DataStreamsException.class, () -> borrowed.get().open((byte[]) null));
            System.out.println("probe: open() on a borrowed candidate after its callback -> "
                + afterCallback.getClass().getName() + ": " + afterCallback.getMessage());

            CompletableFuture<DittoDataStream> pending = pair.client().getDataStreams().connect(pair.serverKey(), "taken",
                new DittoDataStreamConnectOptions.Builder().build(), DittoDataStreamCandidate::open).toCompletableFuture();
            DittoDataStreamAcceptorCandidate later = taken.poll(20, TimeUnit.SECONDS);
            assertNotNull(later);
            DittoDataStream serverSide = later.open(null, inbound -> received.add(new String(inbound.getPayload(), StandardCharsets.UTF_8)));
            later.close();
            DittoDataStream clientSide = pending.get(20, TimeUnit.SECONDS);
            await(clientSide.send("late".getBytes(StandardCharsets.UTF_8)));
            assertEquals("late", received.poll(10, TimeUnit.SECONDS));
            assertNotNull(first);
            assertNotNull(second);
            serverSide.close();
        }
    }

    private static DittoDataStream connectWithRetryOnce(Pair pair, String topic) throws Exception {
        return pair.client().getDataStreams().connect(pair.serverKey(), topic,
            new DittoDataStreamConnectOptions.Builder().timeoutMs(5000).build(), DittoDataStreamCandidate::open)
            .toCompletableFuture().get(20, TimeUnit.SECONDS);
    }

    @Test
    void closingTheAcceptorKeepsOpenStreams() throws Exception {
        Pair pair = connectedPair();
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        DittoDataStreamAcceptor acceptor = pair.server().getDataStreams().bindTopic("keep", candidate ->
            candidate.open(null, inbound -> received.add(new String(inbound.getPayload(), StandardCharsets.UTF_8))));
        DittoDataStream stream = connectWithRetry(pair.client(), pair.serverKey(), "keep",
            new DittoDataStreamConnectOptions.Builder().build(), DittoDataStreamCandidate::open);
        acceptor.close();
        await(stream.send("still-open".getBytes(StandardCharsets.UTF_8)));
        assertEquals("still-open", received.poll(10, TimeUnit.SECONDS));
        ExecutionException e = assertThrows(ExecutionException.class, () -> connectWithRetryOnce(pair, "keep"));
        DittoException.DataStreamsException dse = assertInstanceOf(DittoException.DataStreamsException.class, e.getCause());
        System.out.println("probe: connect after acceptor closed -> " + dse.getConnectionReason());
        assertEquals(DittoException.DataStreamsConnectionErrorReason.CONNECTION_REJECTED, dse.getConnectionReason());
        stream.close();
    }
}

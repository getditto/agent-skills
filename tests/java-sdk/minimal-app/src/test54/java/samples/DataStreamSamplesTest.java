package samples;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoDataStream;
import com.ditto.java.DittoDataStreamAcceptor;
import com.ditto.java.DittoDataStreamAcceptorCandidate;
import com.ditto.java.DittoDataStreamConnectOptions;
import com.ditto.java.DittoDataStreamReliability;
import com.ditto.java.DittoDataStreamSendOperation;
import com.ditto.java.DittoDataStreamSendStatus;
import com.ditto.java.DittoDataStreamStatus;
import com.ditto.java.DittoException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import probes.TestDitto;

import java.io.File;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Executed samples for skills/java-sdk/references/data-streams.md (5.4.0+). */
class DataStreamSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    private record Pair(Ditto server, Ditto client, String serverKey) {}

    /** Two peers joined by TCP loopback only (LAN and Bluetooth off). */
    private Pair pair(DittoConfig.Builder serverConfig, DittoConfig.Builder clientConfig) throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        Ditto server = dittos.open(serverConfig.build());
        server.updateTransportConfig(config -> {
            config.peerToPeer().lan().isEnabled(false);
            config.peerToPeer().bluetoothLe().isEnabled(false);
            config.listen().tcp().isEnabled(true).interfaceIp("127.0.0.1").port(port);
        });
        Ditto client = dittos.open(clientConfig.build());
        client.updateTransportConfig(config -> {
            config.peerToPeer().lan().isEnabled(false);
            config.peerToPeer().bluetoothLe().isEnabled(false);
            config.connect().addTcpServers("127.0.0.1:" + port);
        });
        server.getSync().start();
        client.getSync().start();
        String serverKey = server.getPresence().getGraph().getLocalPeer().getPeerKey();
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            if (client.getPresence().getGraph().getRemotePeers().stream()
                    .anyMatch(p -> p.getPeerKey().equals(serverKey))) {
                return new Pair(server, client, serverKey);
            }
            Thread.sleep(100);
        }
        throw new AssertionError("peers did not connect over TCP loopback");
    }

    private Pair pair() throws Exception {
        return pair(dittos.config(TestDitto.freshDir()), dittos.config(TestDitto.freshDir()));
    }

    /** Presence can arrive before the route is usable; retry PEER_NOT_FOUND a few times. */
    private static <T> T retry(java.util.function.Supplier<CompletionStage<T>> connect) throws Exception {
        ExecutionException last = null;
        for (int attempt = 1; attempt <= 5; attempt++) {
            try {
                return connect.get().toCompletableFuture().get(20, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                last = e;
                Thread.sleep(200L * attempt);
            }
        }
        throw last;
    }

    @Test
    void bindConnectSendClose() throws Exception {
        Pair pair = pair();
        Ditto ditto = pair.server();
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        BlockingQueue<String> threads = new LinkedBlockingQueue<>();

        // snippet:start java-datastreams-bind
        DittoDataStreamAcceptor acceptor = ditto.getDataStreams().bindTopic("telemetry", candidate -> {
            // Decide inside the callback: open(), take() for later, or return to reject.
            String from = candidate.getPeerKeyString();
            candidate.open(inbound -> {
                // The payload is only valid inside this callback; getPayload() returns a copy.
                String text = new String(inbound.getPayload(), StandardCharsets.UTF_8);
                received.add(from.substring(0, 8) + ": " + text);
            });
        });
        // Keep `acceptor` for as long as the topic should accept; close() stops new
        // connections but leaves already-open streams running.
        // snippet:end java-datastreams-bind

        String peerKey = pair.serverKey();
        Ditto client = pair.client();
        // snippet:start java-datastreams-connect
        DittoDataStreamConnectOptions options = new DittoDataStreamConnectOptions.Builder()
            .reliability(DittoDataStreamReliability.RELIABLE) // must match the bound topic
            .timeoutMs(5_000)                                 // 0 = default (10 s)
            .build();

        CompletionStage<DittoDataStream> connecting = client.getDataStreams()
            .connect(peerKey, "telemetry", options, candidate -> candidate.open(inbound -> {
                threads.add(Thread.currentThread().getName());
            }));
        // snippet:end java-datastreams-connect
        DittoDataStream stream;
        try {
            stream = connecting.toCompletableFuture().get(20, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            stream = retry(() -> client.getDataStreams().connect(peerKey, "telemetry", options,
                candidate -> candidate.open(inbound -> threads.add(Thread.currentThread().getName()))));
        }

        // snippet:start java-datastreams-send
        byte[] payload = "speed=42".getBytes(StandardCharsets.UTF_8);
        if (payload.length > stream.getMaxSendSize()) {
            throw new IllegalArgumentException("payload too large for one message");
        }
        DittoDataStreamSendStatus status = stream.send(payload)
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        // SENT means handed to the transport, not acknowledged by the peer's application.
        if (status != DittoDataStreamSendStatus.SENT) {
            System.err.println("send ended as " + status);
        }

        stream.sendAndForget("heartbeat".getBytes(StandardCharsets.UTF_8)); // no status
        // snippet:end java-datastreams-send
        assertEquals(DittoDataStreamSendStatus.SENT, status);
        assertTrue(received.poll(10, TimeUnit.SECONDS).endsWith(": speed=42"));
        assertTrue(received.poll(10, TimeUnit.SECONDS).endsWith(": heartbeat"));

        // snippet:start java-datastreams-close
        DittoDataStreamStatus closed = stream.closeSync()       // flush, then close
            .toCompletableFuture().get(10, TimeUnit.SECONDS);   // CLOSED_BY_LOCAL
        acceptor.close();                                       // stop accepting
        // snippet:end java-datastreams-close
        assertEquals(DittoDataStreamStatus.CLOSED_BY_LOCAL, closed);

        stream.sendAndForget(payload); // closed stream: documented no-op
        System.out.println("sendAndForget after close: no exception");
    }

    @Test
    void receiveThreadAndMonitoredSendAndThrowingHandler() throws Exception {
        Pair pair = pair();
        BlockingQueue<String> threads = new LinkedBlockingQueue<>();
        BlockingQueue<String> got = new LinkedBlockingQueue<>();
        AtomicReference<DittoDataStream> serverSide = new AtomicReference<>();
        DittoDataStreamAcceptor acceptor = pair.server().getDataStreams().bindTopic("throwing", candidate ->
            serverSide.set(candidate.open((byte[]) null, inbound -> {
                threads.add(Thread.currentThread().getName());
                String text = new String(inbound.getPayload(), StandardCharsets.UTF_8);
                got.add(text);
                if (text.equals("boom")) throw new IllegalStateException("handler failed");
            })));
        DittoDataStream stream = retry(() -> pair.client().getDataStreams()
            .connect(pair.serverKey(), "throwing", candidate -> candidate.open()));

        // snippet:start java-datastreams-send-operation
        DittoDataStreamSendStatus finalStatus = stream.send(
            "frame-1".getBytes(StandardCharsets.UTF_8),
            operation -> {
                // Observe (or operation.cancel()) while the send is in flight.
                CompletableFuture<DittoDataStreamSendStatus> done = new CompletableFuture<>();
                awaitTerminal(operation, done);
                return done;
            }).toCompletableFuture().get(10, TimeUnit.SECONDS);
        // snippet:end java-datastreams-send-operation
        assertEquals(DittoDataStreamSendStatus.SENT, finalStatus);
        assertEquals("frame-1", got.poll(10, TimeUnit.SECONDS));

        assertEquals(DittoDataStreamSendStatus.SENT, stream.send("boom".getBytes(StandardCharsets.UTF_8))
            .toCompletableFuture().get(10, TimeUnit.SECONDS));
        assertEquals("boom", got.poll(10, TimeUnit.SECONDS));
        stream.sendAndForget("after".getBytes(StandardCharsets.UTF_8));
        String after = got.poll(5, TimeUnit.SECONDS);
        String serverStatus = statusOf(serverSide.get());
        System.out.println("after a throwing inbound handler, next message = " + after
            + "; server stream status poll: " + serverStatus);
        System.out.println("receive threads = " + threads);
        assertEquals("after", after, "a throwing receive handler must not close the stream");
        assertEquals("OPEN", serverStatus);
        stream.close();
        acceptor.close();
    }

    private static String statusOf(DittoDataStream stream) {
        CompletableFuture<DittoDataStreamStatus> f = stream.waitUntilClosed().toCompletableFuture();
        return f.isDone() ? String.valueOf(f.join()) : "OPEN";
    }

    // snippet:start java-datastreams-await-terminal
    /** Follows awaitStatusChange() while PENDING; treats UNKNOWN as terminal too. */
    static void awaitTerminal(DittoDataStreamSendOperation operation,
                              CompletableFuture<DittoDataStreamSendStatus> done) {
        try {
            DittoDataStreamSendStatus current = operation.getStatus();
            if (current != DittoDataStreamSendStatus.PENDING) {
                done.complete(current);
                return;
            }
        } catch (DittoException e) {
            done.completeExceptionally(e);
            return;
        }
        operation.awaitStatusChange().whenComplete((status, error) -> {
            if (error != null) done.completeExceptionally(error);
            else if (status == DittoDataStreamSendStatus.PENDING) awaitTerminal(operation, done);
            else done.complete(status);
        });
    }
    // snippet:end java-datastreams-await-terminal

    @Test
    void argumentsCompressionUnreliableAndTake() throws Exception {
        Pair pair = pair();
        Ditto ditto = pair.server();
        BlockingQueue<String> got = new LinkedBlockingQueue<>();

        // snippet:start java-datastreams-arguments
        // Acceptor: read the connector's arguments, answer with our own, or reject.
        DittoDataStreamAcceptor acceptor = ditto.getDataStreams().bindTopic(
            "video", DittoDataStreamReliability.UNRELIABLE, candidate -> {
                byte[] request = candidate.getArguments(); // null when none were sent
                String wanted = request == null ? "" : new String(request, StandardCharsets.UTF_8);
                if (!wanted.startsWith("cam=")) return;      // returning without open() rejects
                candidate.open("ok".getBytes(StandardCharsets.UTF_8),
                    inbound -> got.add(new String(inbound.getPayload(), StandardCharsets.UTF_8)));
            });

        // Connector: reliability must match the topic. requestCompression(true) works on
        // RELIABLE topics only; an UNRELIABLE topic rejects it with CONNECTION_REJECTED.
        DittoDataStreamConnectOptions options = new DittoDataStreamConnectOptions.Builder()
            .reliability(DittoDataStreamReliability.UNRELIABLE)
            .arguments("cam=front".getBytes(StandardCharsets.UTF_8))
            .build();
        // snippet:end java-datastreams-arguments
        AtomicReference<byte[]> reply = new AtomicReference<>();
        DittoDataStream stream = retry(() -> pair.client().getDataStreams()
            .connect(pair.serverKey(), "video", options, candidate -> {
                reply.set(candidate.getArguments());
                return candidate.open();
            }));
        assertArrayEquals("ok".getBytes(StandardCharsets.UTF_8), reply.get());
        DittoDataStreamSendStatus s = stream.send("frame".getBytes(StandardCharsets.UTF_8))
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        String receivedFrame = got.poll(10, TimeUnit.SECONDS);
        System.out.println("unreliable send = " + s + ", received = " + receivedFrame);
        assertEquals(DittoDataStreamSendStatus.SENT, s);
        assertEquals("frame", receivedFrame);
        stream.close();
        acceptor.close();

        // snippet:start java-datastreams-take
        // take() moves the candidate out of the callback so it can be opened later
        // (for example after an async authorization check). Close it if you reject.
        AtomicReference<DittoDataStreamAcceptorCandidate> parked = new AtomicReference<>();
        DittoDataStreamAcceptor deferred = ditto.getDataStreams().bindTopic("deferred",
            candidate -> parked.set(candidate.take()));   // open or close it later
        // snippet:end java-datastreams-take
        CompletableFuture<DittoDataStream> connecting = pair.client().getDataStreams()
            .connect(pair.serverKey(), "deferred", candidate -> candidate.open()).toCompletableFuture();
        long deadline = System.currentTimeMillis() + 20_000;
        while (parked.get() == null && System.currentTimeMillis() < deadline) Thread.sleep(50);
        assertNotNull(parked.get());
        DittoDataStream later = parked.get().open();
        DittoDataStream clientSide = connecting.get(20, TimeUnit.SECONDS);
        assertEquals(DittoDataStreamSendStatus.SENT, clientSide.send(new byte[] {1})
            .toCompletableFuture().get(10, TimeUnit.SECONDS));
        later.close();
        clientSide.close();
        deferred.close();
    }

    @Test
    void errorsByReason() throws Exception {
        Pair pair = pair();
        Ditto ditto = pair.client();
        String peerKey = pair.serverKey();
        String result;
        // snippet:start java-datastreams-errors
        try {
            DittoDataStream stream = ditto.getDataStreams()
                .connect(peerKey, "telemetry", candidate -> candidate.open())
                .toCompletableFuture().get(20, TimeUnit.SECONDS);
            result = "connected to " + stream.getPeerKeyString();
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof DittoException.DataStreamsException failure)) throw e;
            var reason = failure.getConnectionReason(); // null for non-connect failures
            result = switch (reason == null ? DittoException.DataStreamsConnectionErrorReason.INTERNAL_ERROR : reason) {
                case PEER_NOT_FOUND, PEER_DISCONNECTED, HANDSHAKE_TIMED_OUT -> "retry later: " + reason;
                case CONNECTION_REJECTED -> "no acceptor on that topic, or it refused: " + reason;
                case DISABLED_AT_STARTUP -> "Data Streams are disabled on this peer";
                default -> "failed: " + failure.getMessage();
            };
        }
        // snippet:end java-datastreams-errors
        System.out.println("no acceptor bound -> " + result);
        assertTrue(result.contains("CONNECTION_REJECTED") || result.contains("PEER_NOT_FOUND"), result);

        DittoException.DataStreamsException bad = assertThrows(DittoException.DataStreamsException.class,
            () -> ditto.getDataStreams().bindTopic("not-valid!", c -> { }));
        System.out.println("invalid topic -> bindReason=" + bad.getBindReason() + " msg=" + bad.getMessage());
    }

    @Test
    void connectCancellation() throws Exception {
        Pair pair = pair();
        CountDownLatch inAcceptor = new CountDownLatch(1);
        CountDownLatch releaseAcceptor = new CountDownLatch(1);
        DittoDataStreamAcceptor slow = pair.server().getDataStreams().bindTopic("slow", c -> {
            inAcceptor.countDown();
            try { releaseAcceptor.await(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        });
        try {
            CompletableFuture<DittoDataStream> pending = null;
            for (int attempt = 1; attempt <= 5; attempt++) {
                pending = pair.client().getDataStreams()
                    .connect(pair.serverKey(), "slow", candidate -> candidate.open()).toCompletableFuture();
                if (inAcceptor.await(2, TimeUnit.SECONDS)) break;
                if (pending.isDone()) Thread.sleep(200L * attempt);
                else break;
            }
            assertNotNull(pending);
            assertTrue(inAcceptor.await(10, TimeUnit.SECONDS), "acceptor never saw the connect");
            boolean cancelled = pending.cancel(true);
            System.out.println("connect cancel returned " + cancelled + ", isCancelled=" + pending.isCancelled());
            assertTrue(cancelled);
            assertThrows(CancellationException.class, pending::join);
        } finally {
            releaseAcceptor.countDown();
            slow.close();
        }
    }

    @Test
    void disabledAtStartup() throws Exception {
        String databaseId = TestDitto.DATABASE_ID;
        File directory = TestDitto.freshDir();
        // snippet:start java-datastreams-disable
        DittoConfig config = new DittoConfig.Builder(databaseId)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(directory)
            // Read once at startup. Data Streams are on by default on 5.4 Java.
            .systemParameters(Map.of("ngn_data_streams_enabled", false))
            .build();
        // snippet:end java-datastreams-disable
        Ditto ditto = dittos.open(config);
        DittoException.DataStreamsException e = assertThrows(DittoException.DataStreamsException.class,
            () -> ditto.getDataStreams().bindTopic("telemetry", c -> { }));
        System.out.println("disabled bind -> " + e.getBindReason() + " / " + e.getMessage());
        assertEquals(DittoException.DataStreamsBindErrorReason.DISABLED_AT_STARTUP, e.getBindReason());

        CompletableFuture<DittoDataStream> c = ditto.getDataStreams()
            .connect("pkAAAA", "telemetry", cand -> cand.open()).toCompletableFuture();
        ExecutionException ce = assertThrows(ExecutionException.class, () -> c.get(20, TimeUnit.SECONDS));
        DittoException.DataStreamsException dse = assertInstanceOf(DittoException.DataStreamsException.class, ce.getCause());
        System.out.println("disabled connect -> " + dse.getConnectionReason() + " / " + dse.getMessage());
    }

    @Test
    void oversizePayload() throws Exception {
        Pair pair = pair();
        DittoDataStreamAcceptor acceptor = pair.server().getDataStreams().bindTopic("big",
            c -> c.open((byte[]) null, inbound -> { }));
        DittoDataStream stream = retry(() -> pair.client().getDataStreams()
            .connect(pair.serverKey(), "big", candidate -> candidate.open()));
        System.out.println("maxSendSize=" + stream.getMaxSendSize());
        byte[] big = new byte[8 * 1024 * 1024];
        long t = System.currentTimeMillis();
        DittoDataStreamSendStatus s = stream.send(big).toCompletableFuture().get(60, TimeUnit.SECONDS);
        System.out.println("8 MiB send -> " + s + " in " + (System.currentTimeMillis() - t) + " ms");
        assertEquals(DittoDataStreamSendStatus.SENT, s);
        stream.close();
        acceptor.close();
    }
}

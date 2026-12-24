package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoDataStream;
import com.ditto.java.DittoDataStreamAcceptor;
import com.ditto.java.DittoDataStreamConnectOptions;
import com.ditto.java.DittoDataStreamReliability;
import com.ditto.java.DittoDataStreamSendStatus;
import com.ditto.java.DittoException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * references/data-streams.md, "Compression": requestCompression(true) against a RELIABLE
 * and an UNRELIABLE topic between two peers over TCP loopback (5.4.0+).
 */
class DataStreamCompressionSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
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
        String serverKey = server.getPresence().getGraph().getLocalPeer().getPeerKey();
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            if (client.getPresence().getGraph().getRemotePeers().stream().anyMatch(p -> p.getPeerKey().equals(serverKey))) {
                return new Ditto[] {server, client};
            }
            Thread.sleep(100);
        }
        throw new AssertionError("peers did not see each other");
    }

    /** Returns the stream, or rethrows the last failure after retries (the bind may not have propagated yet). */
    private static DittoDataStream connect(Ditto client, String serverKey, String topic,
                                           DittoDataStreamConnectOptions options) throws Exception {
        ExecutionException last = null;
        for (int attempt = 1; attempt <= 4; attempt++) {
            try {
                return client.getDataStreams().connect(serverKey, topic, options, candidate -> candidate.open())
                    .toCompletableFuture().get(20, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                last = e;
                Thread.sleep(300L * attempt);
            }
        }
        throw last;
    }

    @Test
    void compressionOnReliableAndUnreliableTopics() throws Exception {
        Ditto[] pair = connectedPair();
        Ditto server = pair[0];
        Ditto client = pair[1];
        String serverKey = server.getPresence().getGraph().getLocalPeer().getPeerKey();
        BlockingQueue<byte[]> reliableInbox = new LinkedBlockingQueue<>();
        BlockingQueue<byte[]> unreliableInbox = new LinkedBlockingQueue<>();

        try (DittoDataStreamAcceptor reliable = server.getDataStreams().bindTopic("zipped",
                 candidate -> candidate.open(null, inbound -> reliableInbox.add(inbound.getPayload())));
             DittoDataStreamAcceptor unreliable = server.getDataStreams().bindTopic("zippedudp",
                 DittoDataStreamReliability.UNRELIABLE,
                 candidate -> candidate.open(null, inbound -> unreliableInbox.add(inbound.getPayload())))) {

            assertEquals(DittoDataStreamReliability.RELIABLE, reliable.getReliability());
            assertEquals(DittoDataStreamReliability.UNRELIABLE, unreliable.getReliability());
            byte[] payload = "compress me ".repeat(2_000).getBytes(StandardCharsets.UTF_8);

            // RELIABLE + compression: opens and round-trips.
            DittoDataStream stream = connect(client, serverKey, "zipped",
                new DittoDataStreamConnectOptions.Builder().requestCompression(true).build());
            DittoDataStreamSendStatus status = stream.send(payload).toCompletableFuture().get(20, TimeUnit.SECONDS);
            byte[] received = reliableInbox.poll(10, TimeUnit.SECONDS);
            System.out.println("probe: compression on RELIABLE -> opened, send " + status
                + ", payload intact=" + Arrays.equals(payload, received));
            assertEquals(DittoDataStreamSendStatus.SENT, status);
            assertTrue(Arrays.equals(payload, received));
            stream.close();

            // UNRELIABLE + compression: record what happens.
            DittoDataStreamConnectOptions unreliableZip = new DittoDataStreamConnectOptions.Builder()
                .reliability(DittoDataStreamReliability.UNRELIABLE).requestCompression(true).build();
            String outcome;
            try {
                DittoDataStream udp = connect(client, serverKey, "zippedudp", unreliableZip);
                outcome = "opened";
                udp.close();
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                String reason = cause instanceof DittoException.DataStreamsException ds && ds.getConnectionReason() != null
                    ? String.valueOf(ds.getConnectionReason()) : "-";
                outcome = "failed " + cause.getClass().getSimpleName() + " reason=" + reason + ": " + cause.getMessage();
            }
            System.out.println("probe: compression on UNRELIABLE -> " + outcome);

            // Control: the same UNRELIABLE topic without compression opens.
            DittoDataStream control = connect(client, serverKey, "zippedudp",
                new DittoDataStreamConnectOptions.Builder().reliability(DittoDataStreamReliability.UNRELIABLE).build());
            System.out.println("probe: UNRELIABLE without compression -> opened");
            control.close();

            assertTrue(outcome.startsWith("failed") && outcome.contains("CONNECTION_REJECTED"),
                "expected compression on an UNRELIABLE topic to be rejected, got: " + outcome);
        }
    }
}

package samples;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoAttachment;
import com.ditto.java.DittoAttachmentFetchResult;
import com.ditto.java.DittoAttachmentToken;
import com.ditto.java.DittoStore;
import com.ditto.java.DittoSyncSubscription;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/** 5.3+ samples for skills/java-sdk/references/attachments.md. */
class AttachmentAvailabilitySamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    // snippet:start java-attachments-available-locally
    /** 5.3+: serve a blob only if this peer already has it; never starts a download. */
    static CompletionStage<byte[]> localBytesOrNull(DittoStore store, DittoAttachmentToken token) {
        return store.isAttachmentAvailableLocally(token).thenCompose(local -> local
            // fetchAttachment(token) alone declares a checked DittoException; the
            // (token, handler) overload does not, so pass null inside lambdas.
            ? store.fetchAttachment(token, null).thenApply(result -> {
                  if (!(result instanceof DittoAttachmentFetchResult.Completed completed)) {
                      return null;                    // Deleted before the read completed
                  }
                  try (DittoAttachment attachment = completed.getAttachment()) {
                      return attachment.getData();
                  } catch (java.io.IOException e) {
                      throw new java.io.UncheckedIOException(e);
                  }
              })
            : CompletableFuture.completedFuture(null));
    }
    // snippet:end java-attachments-available-locally

    @Test
    void remoteAvailability() throws Exception {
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

        Path dir = TestDitto.freshDir().toPath();
        Files.createDirectories(dir);
        Path file = dir.resolve("big.bin");
        byte[] bytes = new byte[32 * 1024 * 1024];
        new Random(5).nextBytes(bytes);
        Files.write(file, bytes);
        DittoAttachment created = TestDitto.await(server.getStore().newAttachment(file.toString()));
        TestDitto.await(server.getStore().execute("INSERT INTO COLLECTION photos (image ATTACHMENT) DOCUMENTS (:p)",
            com.ditto.java.serialization.DittoCborSerializable.buildDictionary().put("p",
                com.ditto.java.serialization.DittoCborSerializable.buildDictionary().put("_id", "big").put("image", created).build()).build()));

        DittoSyncSubscription sub = client.getSync().registerSubscription("SELECT * FROM COLLECTION photos (image ATTACHMENT)");
        DittoAttachmentToken token = null;
        long deadline = System.currentTimeMillis() + 30_000;
        while (token == null && System.currentTimeMillis() < deadline) {
            token = TestDitto.await(client.getStore().execute("SELECT * FROM COLLECTION photos (image ATTACHMENT)",
                r -> r.getItems().isEmpty() ? null : r.getItems().get(0).getValue().get("image").asAttachmentTokenOrNull()));
            Thread.sleep(50);
        }
        assertNotNull(token);
        Thread.sleep(1000);
        boolean before = TestDitto.await(client.getStore().isAttachmentAvailableLocally(token));
        System.out.println("probe: remote blob available locally 1 s after doc synced, before fetch -> " + before);
        assertFalse(before);
        byte[] none = TestDitto.await(localBytesOrNull(client.getStore(), token));
        assertTrue(none == null);

        List<String> progress = new CopyOnWriteArrayList<>();
        long start = System.nanoTime();
        DittoAttachmentFetchResult result = client.getStore().fetchAttachment(token, (d, t) -> {
            progress.add(d.toLongData() + "/" + t.toLongData() + "@" + Thread.currentThread().getName());
            return CompletableFuture.completedFuture(null);
        }).toCompletableFuture().get(120, TimeUnit.SECONDS);
        System.out.println("probe: 32 MiB remote fetch " + (System.nanoTime() - start) / 1_000_000 + " ms, progress callbacks="
            + progress.size() + (progress.isEmpty() ? "" : " first=" + progress.get(0) + " last=" + progress.get(progress.size() - 1)));
        try (DittoAttachment a = result.asCompleted().getAttachment()) {
            assertArrayEquals(bytes, a.getData());
        }
        assertTrue(TestDitto.await(client.getStore().isAttachmentAvailableLocally(token)));
        assertArrayEquals(bytes, TestDitto.await(localBytesOrNull(client.getStore(), token)));
        sub.close();
    }
}

package dev.kamil.fabric.claude.usage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class QuotaClientTest {

    private static final String BODY = "{\"five_hour\":{\"utilization\":12.0}}";

    @TempDir
    Path dir;

    private QuotaClient client(QuotaClient.Reply... replies) throws IOException {
        var file = dir.resolve("credentials.json");
        Files.writeString(file, "{\"claudeAiOauth\":{\"accessToken\":\"t\"}}");
        var queue = new ArrayDeque<>(java.util.Arrays.asList(replies));
        return new QuotaClient(file, request -> {
            var reply = queue.poll();
            if (reply == null) {
                throw new IOException("network down");
            }
            return reply;
        });
    }

    @Test
    void failedFetchWithoutSnapshotIsOffline() throws Exception {
        var quota = client().fetch();
        assertEquals(QuotaClient.OFFLINE, quota.error());
        assertTrue(quota.rows().isEmpty());
    }

    @Test
    void failedFetchWithSnapshotIsStaleWithOldNumbers() throws Exception {
        var client = client(new QuotaClient.Reply(200, BODY));
        assertFalse(client.fetch().stale());
        var quota = client.fetch();
        assertTrue(quota.stale());
        assertNull(quota.error());
        assertEquals(12.0, quota.rows().get(0).percent());
    }

    @Test
    void non200IsStaleAndSuccessClearsIt() throws Exception {
        var client = client(new QuotaClient.Reply(200, BODY), new QuotaClient.Reply(500, ""),
                new QuotaClient.Reply(200, BODY));
        client.fetch();
        assertTrue(client.fetch().stale());
        var quota = client.fetch();
        assertFalse(quota.stale());
        assertNull(quota.error());
    }

    @Test
    void successAfterOfflineClearsIt() throws Exception {
        var client = client(new QuotaClient.Reply(500, ""), new QuotaClient.Reply(200, BODY));
        assertEquals(QuotaClient.OFFLINE, client.fetch().error());
        var quota = client.fetch();
        assertNull(quota.error());
        assertFalse(quota.stale());
    }
}

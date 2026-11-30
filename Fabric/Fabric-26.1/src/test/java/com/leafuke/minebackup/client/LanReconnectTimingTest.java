package com.leafuke.minebackup.client;

import com.leafuke.minebackup.config.Config.ClientReconnect;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LanReconnectTimingTest {
    @Test void warningMatchesFirstReachableAttemptIncludingTimeoutTick() {
        for (int limit : new int[]{200, 201, 202}) {
            var session = new LanAutoReconnectController.Session(new ClientReconnect(true, 200, 20, limit));
            boolean attempted = false;
            while (!session.timedOutOnTick()) {
                if (session.readyOnDisconnectedScreen()) { attempted = true; break; }
            }
            assertEquals(limit == 202, attempted);
            assertEquals(attempted, ClientReconnect.allowsFirstAttempt(200, limit));
        }
    }

    @Test void eachSessionKeepsItsRetryInterval() {
        var original = new LanAutoReconnectController.Session(new ClientReconnect(true, 40, 80, 300));
        var later = new LanAutoReconnectController.Session(new ClientReconnect(true, 80, 20, 200));
        original.attempted();
        later.attempted();
        assertEquals(80, original.waitTicks);
        assertEquals(20, later.waitTicks);
    }
}

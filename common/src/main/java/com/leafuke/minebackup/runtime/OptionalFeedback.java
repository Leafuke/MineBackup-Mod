package com.leafuke.minebackup.runtime;

import org.slf4j.LoggerFactory;

/** Only cosmetic callbacks. Never wrap state changes, disconnects or world I/O. */
public final class OptionalFeedback {
    private OptionalFeedback() {}

    public static void run(String context, Runnable send) {
        try {
            send.run();
        } catch (RuntimeException | LinkageError failure) {
            LoggerFactory.getLogger("minebackup").warn("Could not display MineBackup {} feedback", context, failure);
        }
    }
}

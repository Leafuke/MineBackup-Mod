package com.leafuke.minebackup.client;

import com.leafuke.minebackup.restore.RestoreSession;
import net.minecraft.network.chat.Component;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/** Client-only screens are reached through this bridge, including while the server is closed. */
public final class ClientHooks {
    private static volatile Handler handler;

    private ClientHooks() {}

    public static void register(Handler value) { handler = Objects.requireNonNull(value); }
    public static void clear() { handler = null; }

    public static void requestRejoin(RestoreSession.RejoinInfo info, RestoreUiMessages messages,
            BooleanSupplier current, BiConsumer<Boolean, String> completion) {
        Handler client = handler;
        if (client == null) completion.accept(false, "missing_session");
        else client.requestRejoin(info, messages, current, completion);
    }

    public static void showRestoreNotice(Component message, BooleanSupplier current) {
        Handler client = handler;
        if (client != null) client.showRestoreNotice(message, current);
    }

    public interface Handler {
        void requestRejoin(RestoreSession.RejoinInfo info, RestoreUiMessages messages,
                BooleanSupplier current, BiConsumer<Boolean, String> completion);
        void showRestoreNotice(Component message, BooleanSupplier current);
    }
}

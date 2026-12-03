package com.leafuke.minebackup.runtime;

import net.minecraft.network.chat.Component;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

final class RestoreDisconnect {
    private RestoreDisconnect() {}

    static void send(ServerGamePacketListenerImpl listener, Component reason) {
        Method disconnect = MethodHolder.DISCONNECT;
        if (disconnect == null) throw new IllegalStateException("Forge disconnect method was not found");
        try {
            disconnect.invoke(listener, reason);
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("Cannot access the Forge disconnect method", exception);
        } catch (InvocationTargetException exception) {
            throw new IllegalStateException("Forge could not send the disconnect reason", exception.getCause());
        }
    }

    private static final class MethodHolder {
        private static final Method DISCONNECT = find();

        private static Method find() {
            // In 1.20.2 disconnect moved to the common listener and took a new SRG name.
            for (String name : new String[]{"m_294716_", "m_9942_", "disconnect"}) {
                try {
                    return ServerGamePacketListenerImpl.class.getMethod(name, Component.class);
                } catch (NoSuchMethodException ignored) {
                    // Try the next supported mapping namespace.
                }
            }
            return null;
        }
    }
}

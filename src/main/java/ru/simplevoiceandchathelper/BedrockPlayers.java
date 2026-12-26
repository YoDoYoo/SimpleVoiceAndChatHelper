package ru.simplevoiceandchathelper;

import java.lang.reflect.Method;
import java.util.UUID;

final class BedrockPlayers {
    private static Object api;
    private static Method check;
    private static boolean initialized;

    static boolean isBedrock(UUID id) {
        if (!initialized) {
            initialized = true;
            try {
                Class<?> type = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
                api = type.getMethod("getInstance").invoke(null);
                check = type.getMethod("isFloodgatePlayer", UUID.class);
            } catch (ReflectiveOperationException | LinkageError ignored) {

            }
        }
        try {
            return api != null && Boolean.TRUE.equals(check.invoke(api, id));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private BedrockPlayers() {}
}

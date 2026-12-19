package rocha.minigames;

import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Bedrock SimpleForm through Floodgate/Cumulus when present, by
 * reflection only: the bridge is optional, never a dependency (same
 * pattern as the other Lite extensions). Returns false when the
 * Floodgate API is not on this backend (Geyser only on the proxy)
 * and the caller falls back to the ChestGUI, which Geyser still
 * renders for Bedrock players. No reflection toward the old Aura.
 */
public final class BedrockForms {
    private final Logger logger;
    private boolean failureLogged;

    public BedrockForms(Logger logger) {
        this.logger = logger;
    }

    public boolean openSimpleForm(Player player, String title,
                                  String content, List<String> buttons,
                                  Consumer<Integer> onPick) {
        try {
            Class<?> apiClass = Class.forName(
                    "org.geysermc.floodgate.api.FloodgateApi");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            if (api == null) return false;
            Class<?> formClass = Class.forName(
                    "org.geysermc.cumulus.form.SimpleForm");
            Object builder = formClass.getMethod("builder").invoke(null);
            method(builder, "title", String.class).invoke(builder, title);
            method(builder, "content", String.class)
                    .invoke(builder, content == null ? "" : content);
            for (String button : buttons)
                method(builder, "button", String.class)
                        .invoke(builder, button);
            Object handler = consumerProxy(response -> {
                int clicked = (Integer) method(response,
                        "clickedButtonId").invoke(response);
                onPick.accept(clicked);
            });
            method(builder, "validResultHandler", Consumer.class)
                    .invoke(builder, handler);
            Object form = method(builder, "build").invoke(builder);
            Object sent = apiClass.getMethod("sendForm", UUID.class,
                            Class.forName(
                                    "org.geysermc.cumulus.form.Form"))
                    .invoke(api, player.getUniqueId(), form);
            return !Boolean.FALSE.equals(sent);
        } catch (Throwable failure) {
            logOnce(failure);
            return false;
        }
    }

    private interface ResponseHandler {
        void accept(Object response) throws Exception;
    }

    private Object consumerProxy(ResponseHandler handler) {
        return Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Consumer.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("accept")
                            && args.length == 1) {
                        try {
                            handler.accept(args[0]);
                        } catch (Exception ignored) {
                        }
                    }
                    return null;
                });
    }

    private void logOnce(Throwable failure) {
        if (failure instanceof ClassNotFoundException) return;
        if (!failureLogged) {
            failureLogged = true;
            logger.warning("Form Bedrock dos minigames nao enviado "
                    + "(Floodgate/Cumulus): " + failure);
        }
    }

    private static Method method(Object target, String name,
                                 Class<?>... types) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                return type.getMethod(name, types);
            } catch (NoSuchMethodException ignored) {
                type = type.getSuperclass();
            }
        }
        for (Class<?> iface : target.getClass().getInterfaces()) {
            try {
                return iface.getMethod(name, types);
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException(name);
    }
}

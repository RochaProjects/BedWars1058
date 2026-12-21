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
        return openSimpleForm(player, title, content, buttons, onPick,
                null);
    }

    /** SimpleForm buttons with Bedrock texture-path icons. */
    public boolean openSimpleForm(Player player, String title,
                                  String content, List<String> buttons,
                                  List<String> icons,
                                  Consumer<Integer> onPick) {
        return openSimpleForm(player, title, content, buttons, icons,
                onPick, null);
    }

    /**
     * SimpleForm with a close callback: closing the form without
     * picking runs {@code onClose} (duel invite: close = decline).
     */
    public boolean openSimpleForm(Player player, String title,
                                  String content, List<String> buttons,
                                  Consumer<Integer> onPick,
                                  Runnable onClose) {
        return openSimpleForm(player, title, content, buttons, null,
                onPick, onClose);
    }

    public boolean openSimpleForm(Player player, String title,
                                  String content, List<String> buttons,
                                  List<String> icons,
                                  Consumer<Integer> onPick,
                                  Runnable onClose) {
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
            for (int i = 0; i < buttons.size(); i++) {
                String icon = icons == null || i >= icons.size()
                        ? null : icons.get(i);
                if (icon == null || icon.isBlank()) {
                    method(builder, "button", String.class)
                            .invoke(builder, buttons.get(i));
                } else {
                    Class<?> imageClass = Class.forName(
                            "org.geysermc.cumulus.util.FormImage");
                    Class<?> typeClass = Class.forName(
                            "org.geysermc.cumulus.util.FormImage$Type");
                    Object path = Enum.valueOf(
                            (Class<Enum>) typeClass, "PATH");
                    Object image = imageClass.getMethod("of",
                            typeClass, String.class)
                            .invoke(null, path, icon);
                    method(builder, "button", String.class,
                            imageClass).invoke(builder,
                                    buttons.get(i), image);
                }
            }
            Object handler = consumerProxy(response -> {
                int clicked = (Integer) method(response,
                        "clickedButtonId").invoke(response);
                onPick.accept(clicked);
            });
            method(builder, "validResultHandler", Consumer.class)
                    .invoke(builder, handler);
            if (onClose != null) {
                Object closed = consumerProxy(response ->
                        onClose.run());
                try {
                    method(builder, "closedResultHandler",
                            Consumer.class).invoke(builder, closed);
                } catch (NoSuchMethodException ignored) {
                    // Older Cumulus: expiry still resolves the invite.
                }
            }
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

    /**
     * ModalForm (two buttons) for accept/decline prompts; closing it
     * runs {@code onClose}. Returns false without Floodgate so the
     * caller falls back to the Java chest screen.
     */
    public boolean openModalForm(Player player, String title,
                                 String content, String button1,
                                 String button2,
                                 Consumer<Boolean> onPick,
                                 Runnable onClose) {
        try {
            Class<?> apiClass = Class.forName(
                    "org.geysermc.floodgate.api.FloodgateApi");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            if (api == null) return false;
            Class<?> formClass = Class.forName(
                    "org.geysermc.cumulus.form.ModalForm");
            Object builder = formClass.getMethod("builder").invoke(null);
            method(builder, "title", String.class).invoke(builder, title);
            method(builder, "content", String.class)
                    .invoke(builder, content == null ? "" : content);
            method(builder, "button1", String.class)
                    .invoke(builder, button1);
            method(builder, "button2", String.class)
                    .invoke(builder, button2);
            Object handler = consumerProxy(response -> {
                boolean first = (Boolean) method(response,
                        "clickedFirst").invoke(response);
                onPick.accept(first);
            });
            method(builder, "validResultHandler", Consumer.class)
                    .invoke(builder, handler);
            if (onClose != null) {
                Object closed = consumerProxy(response ->
                        onClose.run());
                try {
                    method(builder, "closedResultHandler",
                            Consumer.class).invoke(builder, closed);
                } catch (NoSuchMethodException ignored) {
                }
            }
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

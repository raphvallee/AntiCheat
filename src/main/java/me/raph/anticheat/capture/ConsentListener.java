package me.raph.anticheat.capture;

import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import me.raph.anticheat.config.CaptureConfig;
import me.raph.anticheat.config.PluginConfig;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Asks real players for consent before they enter a server that records sessions: a confirmation dialog in the
 * configuration phase, which holds the connection until they answer (no answer within {@link #TIMEOUT_SECONDS}
 * counts as no). The answer goes to the {@link CaptureManager}, which starts the recording at the join.
 *
 * <p>Bots ({@code capture.bots}) never see it.
 */
public final class ConsentListener implements Listener {

    static final long TIMEOUT_SECONDS = 60L;
    static final Key YES = Key.key("anticheat", "consent/yes");
    static final Key NO = Key.key("anticheat", "consent/no");

    private final CaptureManager capture;
    private final Supplier<PluginConfig> config;
    private final Logger logger;
    private final Map<UUID, CompletableFuture<Boolean>> pending = new ConcurrentHashMap<>();

    public ConsentListener(CaptureManager capture, Supplier<PluginConfig> config, Logger logger) {
        this.capture = capture;
        this.config = config;
        this.logger = logger;
    }

    /**
     * Runs on a connection thread, which may block: the player waits in the loading screen meanwhile.
     */
    @EventHandler
    public void onConfigure(AsyncPlayerConnectionConfigureEvent event) {
        CaptureConfig settings = config.get().capture();
        if (!settings.sessions()) {
            return;
        }
        PlayerConfigurationConnection connection = event.getConnection();
        UUID uuid = connection.getProfile().getId();
        String name = connection.getProfile().getName();
        if (uuid == null || name == null || settings.isBot(name)) {
            return;
        }
        String brand = connection.getClientBrandName();
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        pending.put(uuid, answer);
        boolean accepted;
        try {
            connection.getAudience().showDialog(dialog(settings, brand));
            accepted = answer.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            accepted = false;
            connection.getAudience().closeDialog();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            accepted = false;
        } catch (ExecutionException | RuntimeException e) {
            logger.warn("Consent dialog for {} failed: {}", name, e.toString());
            accepted = false;
        } finally {
            pending.remove(uuid, answer);
        }
        capture.consent(uuid, new CaptureManager.Consent(accepted, System.currentTimeMillis(),
                settings.consentText(), brand));
        if (!accepted && settings.requireConsent()) {
            connection.disconnect(Component.text("This test server only admits players who agree to be recorded."));
        }
    }

    @EventHandler
    public void onClick(PlayerCustomClickEvent event) {
        Key id = event.getIdentifier();
        if (!id.equals(YES) && !id.equals(NO)) {
            return;
        }
        if (!(event.getCommonConnection() instanceof PlayerConfigurationConnection connection)) {
            return;
        }
        UUID uuid = connection.getProfile().getId();
        CompletableFuture<Boolean> answer = uuid == null ? null : pending.get(uuid);
        if (answer != null) {
            answer.complete(id.equals(YES));
        }
    }

    static Dialog dialog(CaptureConfig settings, @Nullable String brand) {
        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(Component.text(settings.consentText())));
        if (!CaptureManager.isVanilla(brand)) {
            String reported = brand == null ? "none" : "'" + brand + "'";
            body.add(DialogBody.plainMessage(Component.text("Your client reported the brand " + reported
                    + ", not vanilla. " + (settings.allowNonVanillaBrand()
                    ? "If you confirm, your session is recorded as a modded client."
                    : "This server only records vanilla clients: you will not be recorded."),
                    NamedTextColor.GOLD)));
        }
        body.add(DialogBody.plainMessage(Component.text("No answer within " + TIMEOUT_SECONDS
                + " seconds counts as no.", NamedTextColor.GRAY)));
        ActionButton yes = ActionButton.builder(Component.text("I confirm, record me", NamedTextColor.GREEN))
                                       .tooltip(Component.text("You join and your gameplay is recorded"))
                                       .action(DialogAction.customClick(YES, null))
                                       .build();
        ActionButton no = ActionButton.builder(Component.text("Do not record me"))
                                      .tooltip(Component.text(settings.requireConsent()
                                              ? "You are disconnected" : "You join without being recorded"))
                                      .action(DialogAction.customClick(NO, null))
                                      .build();
        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(Component.text("Gameplay recording"))
                                .canCloseWithEscape(false)
                                .body(body)
                                .build())
                .type(DialogType.confirmation(yes, no)));
    }
}

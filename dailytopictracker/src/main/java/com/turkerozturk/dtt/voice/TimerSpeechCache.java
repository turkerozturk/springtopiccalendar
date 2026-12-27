package com.turkerozturk.dtt.voice;

import com.turkerozturk.dtt.helper.CountdownSettings;
import com.turkerozturk.dtt.helper.IdleSettings;
import java.util.ArrayList;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

@Service
public class TimerSpeechCache {
    private static final Logger LOG = LoggerFactory.getLogger(TimerSpeechCache.class);
    private static final Pattern WAV_FILE = Pattern.compile("(-?[0-9]+)-[0-9a-f]{64}\\.wav");
    private final VoiceSettings settings;
    private final PiperTtsService piper;
    private final TimerMessages messages;
    private final IdleSettings idle;
    private final Path directory;
    private volatile Set<Path> idleFailures = Set.of();
    private final AtomicBoolean refreshQueued = new AtomicBoolean();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        var thread = new Thread(task, "countdown-speech-cache");
        thread.setDaemon(true);
        return thread;
    });

    public TimerSpeechCache(VoiceSettings settings, PiperTtsService piper, TimerMessages messages,
                            CountdownSettings countdown, IdleSettings idle, @Value("${voice.tts.cacheDir:timer-speech-cache}") String directory) {
        this.settings = settings;
        this.piper = piper;
        this.messages = messages;
        this.idle = idle;
        this.directory = Path.of(directory).toAbsolutePath().normalize().resolve(countdown.browserScope());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        worker.scheduleWithFixedDelay(this::prepare, 0, 60, TimeUnit.SECONDS);
    }

    public void refresh() {
        if (refreshQueued.compareAndSet(false, true)) {
            worker.execute(() -> {
                refreshQueued.set(false);
                prepare();
            });
        }
    }

    public Optional<Path> readyIdle(Locale locale) throws IOException {
        return settings.speechEnabled() && idle.speech() ? ready(idleMessage(locale)) : Optional.empty();
    }

    // Only a state code goes to the browser. Paths and native errors stay on the server.
    public String idleStatus(Locale locale) {
        if (!settings.speechEnabled()) return "off";
        try {
            var voice = model();
            if (!idle.speech()) return "available";
            Path clip = cacheFile(voice, idleMessage(locale));
            if (Files.isRegularFile(clip)) return "ready";
            return idleFailures.contains(clip) ? "failed" : "preparing";
        } catch (IOException | IllegalArgumentException unavailable) {
            return "missing";
        }
    }

    // A preview can use an unsaved phrase, but must never change the scheduled clip or preferences.
    public byte[] previewIdle(String text) throws Exception {
        if (!settings.speechEnabled()) throw new IllegalStateException();
        return piper.synthesize(model(), text);
    }

    private TimerMessages.Message idleMessage(Locale locale) {
        return new TimerMessages.Message(-4, idle.message("idle.reminder.title", locale), TimerMessages.Kind.TEXT, idle.text(locale), false);
    }

    public Optional<Path> ready(TimerMessages.Message message) throws IOException {
        Path file = cacheFile(model(), message);
        return Files.isRegularFile(file) ? Optional.of(file) : Optional.empty();
    }

    public Set<Long> readyMessages(List<TimerMessages.Message> catalog) {
        if (!settings.speechEnabled() || catalog.isEmpty()) return Set.of();
        try {
            var model = model();
            var ready = new HashSet<Long>();
            for (var message : catalog) {
                if (message.kind() == TimerMessages.Kind.TEXT && Files.isRegularFile(cacheFile(model, message))) {
                    ready.add(message.id());
                }
            }
            return ready;
        } catch (IOException | IllegalArgumentException unavailable) {
            return Set.of();
        }
    }

    private PiperVoiceModel model() throws IOException {
        return PiperVoiceModel.read(Path.of(settings.piperModel()));
    }

    // The key changes when the text, voice model or Piper configuration changes.
    private Path cacheFile(PiperVoiceModel model, TimerMessages.Message message) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(model.toString().getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            String hash = HexFormat.of().formatHex(digest.digest(message.content().getBytes(StandardCharsets.UTF_8)));
            return directory.resolve(message.id() + "-" + hash + ".wav");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    void prepare() {
        try {
            boolean enabled = settings.speechEnabled();
            if (!enabled && !Files.isDirectory(directory)) return;
            var spoken = new ArrayList<>(messages.spokenCatalog());
            if (idle.speech()) {
                var english = idleMessage(Locale.ENGLISH);
                var turkish = idleMessage(Locale.forLanguageTag("tr"));
                spoken.add(0, english);
                if (!english.content().equals(turkish.content())) spoken.add(1, turkish);
            }
            // Remove deleted messages even while speech is disabled or the voice files are unavailable.
            var ids = new HashSet<String>();
            spoken.forEach(message -> ids.add(Long.toString(message.id())));
            clean((file, id) -> !ids.contains(id));
            if (!enabled) return;
            var keep = new HashSet<Path>();
            var failed = new HashSet<Path>();
            if (!spoken.isEmpty()) {
                PiperVoiceModel model;
                try {
                    model = model();
                } catch (IOException | IllegalArgumentException unavailable) {
                    return;
                }
                Files.createDirectories(directory);
                for (var message : spoken) {
                    if (Thread.currentThread().isInterrupted()) return;
                    Path file = cacheFile(model, message);
                    keep.add(file);
                    if (Files.isRegularFile(file)) continue;
                    try {
                        write(file, piper.synthesize(model, message.content()));
                    } catch (Exception | LinkageError failure) {
                        if (message.id() == -4) failed.add(file);
                        LOG.warn("Could not prepare countdown message {}", message.id(), failure);
                        // A failing message should not prevent the rest of the catalog from being prepared.
                    }
                }
            }
            idleFailures = Set.copyOf(failed);
            clean((file, id) -> !keep.contains(file));
        } catch (Exception | LinkageError failure) {
            LOG.warn("Could not prepare countdown speech cache", failure);
        }
    }

    private void clean(BiPredicate<Path, String> obsolete) throws IOException {
        if (!Files.isDirectory(directory)) return;
        try (var files = Files.newDirectoryStream(directory, path -> {
            var name = WAV_FILE.matcher(path.getFileName().toString());
            return name.matches() && obsolete.test(path, name.group(1));
        })) {
            for (Path file : files) Files.deleteIfExists(file);
        }
    }

    private void write(Path file, byte[] audio) throws IOException {
        Path temp = Files.createTempFile(directory, "speech-", ".tmp");
        try {
            Files.write(temp, audio);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }
}

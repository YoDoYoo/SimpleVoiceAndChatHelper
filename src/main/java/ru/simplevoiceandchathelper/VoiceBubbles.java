package ru.simplevoiceandchathelper;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.opus.OpusDecoder;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import org.slf4j.LoggerFactory;

public final class VoiceBubbles implements VoicechatPlugin {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("SimpleVoiceAndChatHelper/voice");
    private static final ThreadPoolExecutor WORK = new ThreadPoolExecutor(1, 1, 0,
        TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2048), task -> {
            Thread thread = new Thread(task, "simplevoiceandchathelper-speech");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.DiscardPolicy());
    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static volatile MinecraftServer server;
    private static volatile VoicechatServerApi voice;
    private static VoicechatApi api;
    private static ToneEngine model;
    private static boolean failed;
    private static long ticks;

    private static final class Session implements AutoCloseable {
        final UUID group;
        final boolean whisper;
        final OpusDecoder decoder;
        final ToneEngine.Stream stream;
        long last;
        Session(UUID group, boolean whisper) throws Exception {
            this.group = group;
            this.whisper = whisper;
            stream = model.stream();
            decoder = api.createDecoder();
            last = System.nanoTime();
        }
        public void close() { decoder.close(); }
    }

    @Override public String getPluginId() { return "simplevoiceandchathelper"; }
    @Override public void initialize(VoicechatApi instance) { api = instance; }
    @Override public void registerEvents(EventRegistration registration) {
        registration.registerEvent(MicrophonePacketEvent.class, event -> {
            var sender = event.getSenderConnection();
            if (sender == null || sender.getPlayer() == null || server == null) return;
            voice = event.getVoicechat();
            UUID id = sender.getPlayer().getUuid();
            var group = sender.getGroup();
            UUID groupId = group == null ? null : group.getId();
            boolean whisper = event.getPacket().isWhispering();
            byte[] data = event.getPacket().getOpusEncodedData().clone();
            if (data.length > 0) WORK.execute(() -> process(id, groupId, whisper, data));
        });
    }

    public static void start(MinecraftServer instance) {
        server = instance;
        WORK.execute(() -> {
            try {
                model = new ToneEngine(Path.of("config", "simplevoiceandchathelper", "t-one", "model.onnx"));
                LOG.info("T-one Russian speech model loaded");
            } catch (Exception | LinkageError e) {
                failed = true;
                LOG.error("T-one model could not be loaded", e);
            }
        });
    }

    private static void process(UUID id, UUID group, boolean whisper, byte[] opus) {
        try {
            if (failed || model == null || api == null || server == null) return;
            Session s = SESSIONS.get(id);
            if (s != null && (!Objects.equals(s.group, group) || s.whisper != whisper)) {
                SESSIONS.remove(id);
                s.close();
                s = null;
            }
            if (s == null) {
                if (SESSIONS.size() >= 64) return;
                s = new Session(group, whisper);
                SESSIONS.put(id, s);
            }
            short[] pcm = s.decoder.decode(opus);
            if (pcm == null) return;
            s.last = System.nanoTime();
            for (int i = 0; i + 5 < pcm.length; i += 6) {
                int sum = 0;
                for (int j = 0; j < 6; j++) sum += pcm[i + j];
                s.stream.accept(sum / 6, text -> publish(id, group, whisper, text));
            }
        } catch (Exception | LinkageError e) {
            Session broken = SESSIONS.remove(id);
            if (broken != null) broken.close();
            LOG.warn("T-one could not process a voice packet", e);
        }
    }

    private static UUID currentGroup(VoicechatServerApi v, UUID id) {
        var connection = v.getConnectionOf(id);
        var group = connection == null ? null : connection.getGroup();
        return group == null ? null : group.getId();
    }

    private static void publish(UUID id, UUID group, boolean whisper, String text) {
        MinecraftServer current = server;
        if (text.isBlank() || current == null) return;
        current.execute(() -> {
            VoicechatServerApi v = voice;
            var speaker = current.getPlayerManager().getPlayer(id);
            if (server != current || v == null || speaker == null || !Objects.equals(currentGroup(v, id), group)) return;
            ChatBubbles.show(speaker, text, true, viewer -> maySee(v, id, group, whisper, speaker, viewer));
        });
    }

    private static boolean maySee(VoicechatServerApi v, UUID speakerId, UUID group, boolean whisper,
                                  ServerPlayerEntity speaker, ServerPlayerEntity viewer) {
        try {
            if (!Objects.equals(currentGroup(v, speakerId), group)) return false;
            if (!Objects.equals(currentGroup(v, viewer.getUuid()), group)) return false;
            return !whisper || viewer.squaredDistanceTo(speaker) <= 9;
        } catch (RuntimeException e) { return false; }
    }

    public static void tick(MinecraftServer instance) {
        if (++ticks % 2 == 0 && !WORK.isShutdown() && WORK.getQueue().size() < 100) {
            WORK.execute(() -> {
                long now = System.nanoTime();
                var it = SESSIONS.entrySet().iterator();
                while (it.hasNext()) {
                    var entry = it.next();
                    Session s = entry.getValue();
                    if (now - s.last > TimeUnit.MILLISECONDS.toNanos(450)) {
                        try {
                            s.stream.finish(text -> publish(entry.getKey(), s.group, s.whisper, text));
                        } catch (Exception | LinkageError e) {
                            LOG.warn("Could not finalize T-one speech", e);
                        } finally {
                            s.close();
                            it.remove();
                        }
                    }
                }
            });
        }
    }

    public static void stop() {
        server = null;
        if (!WORK.isShutdown()) {
            WORK.getQueue().clear();
            WORK.execute(() -> {
                SESSIONS.values().forEach(Session::close);
                SESSIONS.clear();
                if (model != null) {
                    try { model.close(); } catch (Exception e) { LOG.warn("Could not close T-one", e); }
                    model = null;
                }
            });
            WORK.shutdown();
        }
    }
}

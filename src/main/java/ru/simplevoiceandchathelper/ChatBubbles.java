package ru.simplevoiceandchathelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.decoration.DisplayEntity;
import io.netty.buffer.Unpooled;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.packet.s2c.play.EntitiesDestroyS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityPassengersSetS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.MutableText;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.AffineTransformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.Vec3d;

public final class ChatBubbles {
    private static final Map<UUID, Bubble> ACTIVE = new HashMap<>();
    private static long tick;
    private static final int MAX_LINES = 3;

    private static final class Bubble {
        final DisplayEntity.TextDisplayEntity display;
        final DisplayEntity.TextDisplayEntity back;
        final ArmorStandEntity bedrock;
        final Predicate<ServerPlayerEntity> audience;
        final Map<UUID, Boolean> viewers = new HashMap<>();
        final Map<UUID, ServerPlayerEntity> seen = new HashMap<>();
        final long expires;

        Bubble(DisplayEntity.TextDisplayEntity display, DisplayEntity.TextDisplayEntity back,
               ArmorStandEntity bedrock,
               Predicate<ServerPlayerEntity> audience, int words) {
            this.display = display;
            this.back = back;
            this.bedrock = bedrock;
            this.audience = audience;
            this.expires = tick + Math.max(120, words * 6L);
        }
    }

    public static void chat(ServerPlayerEntity player, String text) {
        show(player, text, false, viewer -> true);
    }

    public static void show(ServerPlayerEntity player, String text, boolean voice,
                            Predicate<ServerPlayerEntity> audience) {
        if (text == null) return;
        text = text.replaceAll("[\\p{Cntrl}§]", " ").strip();
        if (text.isEmpty()) return;
        text = shorten(text);
        int count = text.split(" ").length;

        Bubble old = ACTIVE.remove(player.getUuid());
        if (old != null) remove(old, player.getEntityWorld().getServer());
        String name = player.getName().getString();
        String icon = voice ? "♫ " : "◆ ";
        var lines = new ArrayList<String>(java.util.List.of(wrap(text).split("\n")));
        int inner = textWidth(icon + name, true);
        for (String line : lines) inner = Math.max(inner, textWidth(line, false));

        MutableText front = Text.literal(icon + name).styled(st -> st.withColor(0xFF8A1F).withBold(true));
        for (String line : lines) front.append(Text.literal("\n" + line).styled(st -> st.withColor(0xFFF0DC)));
        front.append(Text.literal("\n "));

        int rows = lines.size() + 1;
        StringBuilder frame = new StringBuilder();
        for (int i = 0; i < rows; i++)
            frame.append(row(i == 0 ? 0 : i == rows - 1 ? 2 : 1, inner)).append('\n');
        frame.append((char) 0xE01E);
        Text panel = Text.literal(frame.toString()).styled(st -> st.withColor(0xFFFFFF)
            .withFont(new StyleSpriteSource.Font(Identifier.of("bubbles", "chat"))));

        var back = makeDisplay(player, panel, 0f);
        var display = makeDisplay(player, front, 0.01f);
        display.setDisplayFlags(DisplayEntity.TextDisplayEntity.SHADOW_FLAG);

        var bedrock = new ArmorStandEntity(EntityType.ARMOR_STAND, player.getEntityWorld());
        bedrock.setInvisible(true);
        bedrock.setNoGravity(true);
        bedrock.setCustomName(Text.literal(voice ? "♫ " : "◆ ").formatted(Formatting.GOLD)
            .append(Text.literal(player.getName().getString()).formatted(Formatting.GOLD, Formatting.BOLD))
            .append(Text.literal("\n" + wrap(text)).formatted(Formatting.WHITE)));
        bedrock.setCustomNameVisible(true);
        place(display, back, bedrock, player);
        ACTIVE.put(player.getUuid(), new Bubble(display, back, bedrock, audience, count));
    }

    private static String shorten(String text) {

        text = text.replaceAll("(.)\\1{3,}", "$1$1$1");

        var out = new ArrayList<String>();
        String[] words = text.split("(?U)\\s+");
        for (int i = 0, next; i < words.length; i = next) {
            next = i + 1;
            while (next < words.length && words[next].equalsIgnoreCase(words[i])) next++;
            out.add(words[i]);
            if (next - i > 2) out.add("×" + (next - i));
            else if (next - i == 2) out.add(words[i]);
        }
        String result = String.join(" ", out);
        String[] lines = wrap(result).split("\n");
        if (lines.length <= MAX_LINES) return result;
        String cut = String.join(" ", java.util.Arrays.copyOf(lines, MAX_LINES));
        return cut.substring(0, cut.offsetByCodePoints(cut.length(), -2)).strip() + "…";
    }

    private static DisplayEntity.TextDisplayEntity makeDisplay(ServerPlayerEntity player, Text text, float depth) {
        var d = new DisplayEntity.TextDisplayEntity(EntityType.TEXT_DISPLAY, player.getEntityWorld());
        d.setBillboardMode(DisplayEntity.BillboardMode.CENTER);
        d.setLineWidth(1000);
        d.setBackground(0);
        d.setTransformation(new AffineTransformation(new Vector3f(0f, 0.6f, depth),
            new Quaternionf(), new Vector3f(1f, 1f, 1f), new Quaternionf()));
        d.setText(text);
        return d;
    }

    private static String row(int type, int inner) {
        int base = 0xE000 + type * 10;
        StringBuilder out = new StringBuilder().append((char) base).append('\uF801');
        for (int left = inner; left > 0;) {
            int i = Math.min(7, 31 - Integer.numberOfLeadingZeros(left));
            out.append((char) (base + 2 + i)).append('\uF801');
            left -= 1 << i;
        }
        return out.append((char) (base + 1)).append('\uF801').toString();
    }

    private static int textWidth(String s, boolean bold) {
        return s.codePoints().map(c -> {
            int w = "i!,.:;|'".indexOf(c) >= 0 ? 2 : "l`".indexOf(c) >= 0 ? 3
                : " tI[]".indexOf(c) >= 0 ? 4 : "fk<>\"(){}*".indexOf(c) >= 0 ? 5
                : "@~".indexOf(c) >= 0 ? 7 : c > 0x2000 ? 9 : c >= 0x400 && c < 0x500 ? 7 : 6;
            return bold ? w + 1 : w;
        }).sum();
    }

    private static String wrap(String text) {
        StringBuilder out = new StringBuilder();
        int width = 0;
        for (String word : text.split(" ")) {
            int length = word.codePointCount(0, word.length());
            if (width > 0) {
                if (width + 1 + length > 22) { out.append('\n'); width = 0; }
                else { out.append(' '); width++; }
            }
            for (int i = 0; i < word.length();) {
                int cp = word.codePointAt(i);
                if (width >= 22) { out.append('\n'); width = 0; }
                out.appendCodePoint(cp);
                width++;
                i += Character.charCount(cp);
            }
        }
        return out.toString();
    }

    private static void place(Entity display, Entity back, Entity bedrock, ServerPlayerEntity player) {
        double top = player.getY() + player.getHeight();
        display.setPosition(player.getX(), top, player.getZ());
        back.setPosition(player.getX(), top, player.getZ());
        bedrock.setPosition(player.getX(), top + 0.55, player.getZ());
    }

    private static void attach(ServerPlayerEntity viewer, ServerPlayerEntity speaker, Bubble bubble) {
        var real = speaker.getPassengerList();
        int[] ids = new int[real.size() + 2];
        for (int i = 0; i < real.size(); i++) ids[i] = real.get(i).getId();
        ids[real.size()] = bubble.back.getId();
        ids[real.size() + 1] = bubble.display.getId();
        var buf = new PacketByteBuf(Unpooled.buffer());
        buf.writeVarInt(speaker.getId());
        buf.writeIntArray(ids);
        viewer.networkHandler.sendPacket(EntityPassengersSetS2CPacket.CODEC.decode(buf));
        buf.release();
    }

    public static void tick(MinecraftServer server) {
        tick++;
        var iterator = ACTIVE.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var bubble = entry.getValue();
            var speaker = server.getPlayerManager().getPlayer(entry.getKey());
            if (speaker == null || !speaker.isAlive() || tick >= bubble.expires
                || speaker.isSpectator() || speaker.isInvisible()
                || speaker.getEntityWorld() != bubble.display.getEntityWorld()) {
                remove(bubble, server);
                iterator.remove();
                continue;
            }
            Vec3d oldBedrock = position(bubble.bedrock);
            place(bubble.display, bubble.back, bubble.bedrock, speaker);
            for (var viewer : server.getPlayerManager().getPlayerList()) {
                UUID id = viewer.getUuid();

                if (bubble.seen.get(id) != viewer) bubble.viewers.remove(id);
                bubble.seen.put(id, viewer);
                boolean allowed = viewer.getEntityWorld() == speaker.getEntityWorld()
                    && viewer.squaredDistanceTo(speaker) <= 48 * 48 && bubble.audience.test(viewer);
                if (!allowed) {
                    Boolean bedrock = bubble.viewers.remove(id);
                    if (bedrock != null) destroy(viewer, bubble, bedrock);
                } else if (!bubble.viewers.containsKey(id)) {
                    boolean bedrock = BedrockPlayers.isBedrock(id);
                    bubble.viewers.put(id, bedrock);
                    if (bedrock) spawn(viewer, bubble.bedrock);
                    else {
                        spawn(viewer, bubble.back);
                        spawn(viewer, bubble.display);
                        attach(viewer, speaker, bubble);
                    }
                } else if (bubble.viewers.get(id)) {
                    move(viewer, bubble.bedrock, oldBedrock);
                } else if (tick % 10 == 0) {
                    attach(viewer, speaker, bubble);
                }
            }
            bubble.viewers.keySet().removeIf(id -> server.getPlayerManager().getPlayer(id) == null);
        }
    }

    private static Vec3d position(Entity entity) {
        return new Vec3d(entity.getX(), entity.getY(), entity.getZ());
    }

    private static void spawn(ServerPlayerEntity viewer, Entity entity) {
        viewer.networkHandler.sendPacket(new EntitySpawnS2CPacket(entity, 0, entity.getBlockPos()));
        viewer.networkHandler.sendPacket(new EntityTrackerUpdateS2CPacket(
            entity.getId(), entity.getDataTracker().getChangedEntries()));
    }

    private static void move(ServerPlayerEntity viewer, Entity entity, Vec3d old) {
        long x = Math.round(entity.getX() * 4096) - Math.round(old.x * 4096);
        long y = Math.round(entity.getY() * 4096) - Math.round(old.y * 4096);
        long z = Math.round(entity.getZ() * 4096) - Math.round(old.z * 4096);
        if ((x | y | z) != 0 && x >= Short.MIN_VALUE && x <= Short.MAX_VALUE
            && y >= Short.MIN_VALUE && y <= Short.MAX_VALUE && z >= Short.MIN_VALUE && z <= Short.MAX_VALUE)
            viewer.networkHandler.sendPacket(new EntityS2CPacket.MoveRelative(
                entity.getId(), (short)x, (short)y, (short)z, false));
    }

    private static void destroy(ServerPlayerEntity viewer, Bubble bubble, boolean bedrock) {
        viewer.networkHandler.sendPacket(bedrock
            ? new EntitiesDestroyS2CPacket(bubble.bedrock.getId())
            : new EntitiesDestroyS2CPacket(bubble.back.getId(), bubble.display.getId()));
    }

    private static void remove(Bubble bubble, MinecraftServer server) {
        if (server == null) return;
        for (UUID id : new ArrayList<>(bubble.viewers.keySet())) {
            var viewer = server.getPlayerManager().getPlayer(id);
            if (viewer != null) destroy(viewer, bubble, bubble.viewers.get(id));
        }
    }

    public static void clear() { ACTIVE.clear(); }
    private ChatBubbles() {}
}

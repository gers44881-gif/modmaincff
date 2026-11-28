package com.friendmod;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * Маленькое сообщение от игры игрока к серверу:
 * "Другу с таким-то номером дали такую-то команду".
 */
public record FriendCommandPayload(int entityId, String command) implements CustomPayload {
    public static final CustomPayload.Id<FriendCommandPayload> ID =
            new CustomPayload.Id<>(Identifier.of(FriendMod.MOD_ID, "command"));

    public static final PacketCodec<RegistryByteBuf, FriendCommandPayload> CODEC = PacketCodec.tuple(
            PacketCodecs.VAR_INT, FriendCommandPayload::entityId,
            PacketCodecs.STRING, FriendCommandPayload::command,
            FriendCommandPayload::new
    );

    @Override
    public Id<? extends CustomPayload> getId() {
        return ID;
    }
}

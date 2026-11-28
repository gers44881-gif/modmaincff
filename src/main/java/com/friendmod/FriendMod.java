package com.friendmod;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/**
 * Главный класс мода. Здесь мы:
 *  1) регистрируем нашего Друга как нового моба,
 *  2) включаем команду /friend, которая его призывает,
 *  3) слушаем чат, чтобы Друг отвечал на сообщения,
 *  4) принимаем нажатия кнопок из меню (клавиша R).
 */
public class FriendMod implements ModInitializer {
    public static final String MOD_ID = "friendmod";

    public static final EntityType<FriendEntity> FRIEND = Registry.register(
            Registries.ENTITY_TYPE,
            Identifier.of(MOD_ID, "friend"),
            EntityType.Builder.create(FriendEntity::new, SpawnGroup.MISC)
                    .dimensions(0.6f, 1.8f)
                    .eyeHeight(1.62f)
                    .maxTrackingRange(10)
                    .build("friend")
    );

    @Override
    public void onInitialize() {
        // Здоровье, скорость, сила удара
        FabricDefaultAttributeRegistry.register(FRIEND, FriendEntity.createFriendAttributes());

        // Пакет "кнопка в меню нажата" (от игрока к серверу)
        PayloadTypeRegistry.playC2S().register(FriendCommandPayload.ID, FriendCommandPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(FriendCommandPayload.ID, (payload, context) -> {
            ServerPlayerEntity player = context.player();
            player.getServer().execute(() -> {
                Entity e = player.getWorld().getEntityById(payload.entityId());
                if (e instanceof FriendEntity friend && friend.isOwner(player)
                        && friend.squaredDistanceTo(player) < 64 * 64) {
                    friend.claimOwner(player);
                    friend.handleCommand(payload.command(), player, false);
                }
            });
        });

        // Друг читает чат
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            String text = message.getContent().getString();
            List<FriendEntity> friends = sender.getServerWorld().getEntitiesByClass(
                    FriendEntity.class, sender.getBoundingBox().expand(128), f -> f.isOwner(sender));
            for (FriendEntity friend : friends) {
                friend.onChat(text, sender);
            }
        });

        // Команда /friend — призвать друга
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(CommandManager.literal("friend").executes(ctx -> {
                    ServerPlayerEntity player = ctx.getSource().getPlayerOrThrow();
                    ServerWorld world = player.getServerWorld();
                    FriendEntity friend = FRIEND.create(world);
                    if (friend == null) return 0;
                    Vec3d look = player.getRotationVector();
                    friend.refreshPositionAndAngles(
                            player.getX() + look.x * 2, player.getY(), player.getZ() + look.z * 2,
                            player.getYaw() + 180f, 0f);
                    friend.claimOwner(player);
                    friend.setCustomName(Text.literal("Друг"));
                    friend.setCustomNameVisible(true);
                    world.spawnEntity(friend);
                    friend.say("Привет! Я твой друг. Пиши мне в чат или нажми R рядом со мной.");
                    return 1;
                })));
    }
}

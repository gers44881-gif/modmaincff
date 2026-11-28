package com.friendmod.client;

import com.friendmod.FriendEntity;
import com.friendmod.FriendMod;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.Comparator;
import java.util.List;

/**
 * Часть мода, которая работает только в игре у игрока:
 * внешний вид Друга и клавиша R.
 */
public class FriendModClient implements ClientModInitializer {
    private static KeyBinding menuKey;

    @Override
    public void onInitializeClient() {
        EntityRendererRegistry.register(FriendMod.FRIEND, FriendRenderer::new);

        menuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.friendmod.menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_R, "category.friendmod"));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (menuKey.wasPressed()) {
                if (client.player == null || client.world == null) continue;

                FriendEntity friend = null;
                if (client.targetedEntity instanceof FriendEntity f) {
                    friend = f; // смотрим прямо на друга
                } else {
                    List<FriendEntity> near = client.world.getEntitiesByClass(
                            FriendEntity.class, client.player.getBoundingBox().expand(6), e -> true);
                    friend = near.stream()
                            .min(Comparator.comparingDouble(e -> e.squaredDistanceTo(client.player)))
                            .orElse(null);
                }

                if (friend == null) {
                    client.player.sendMessage(Text.literal("Рядом нет друга. Подойди ближе!"), true);
                } else {
                    client.setScreen(new FriendScreen(friend.getId(), friend.getName()));
                }
            }
        });
    }
}

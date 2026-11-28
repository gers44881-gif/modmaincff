package com.friendmod.client;

import com.friendmod.FriendCommandPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/**
 * Меню просьб, которое открывается по клавише R.
 * Хочешь добавить кнопку — допиши строчку в BUTTONS
 * и такую же команду в FriendEntity.handleCommand.
 */
public class FriendScreen extends Screen {
    private static final String[][] BUTTONS = {
            {"Иди за мной", "follow"},
            {"Стой здесь", "stay"},
            {"Добудь дерево", "wood"},
            {"Добудь камень", "stone"},
            {"Добудь уголь", "coal"},
            {"Добудь железо", "iron"},
            {"Добудь еду", "food"},
            {"Собери урожай", "harvest"},
            {"Отдай вещи", "give"},
            {"Что делаешь?", "status"},
    };

    private final int friendId;

    public FriendScreen(int friendId, Text friendName) {
        super(Text.literal("Что попросить у ").append(friendName).append("?"));
        this.friendId = friendId;
    }

    @Override
    protected void init() {
        int bw = 150, bh = 20, gap = 4;
        int left = this.width / 2 - bw - gap / 2;
        int top = this.height / 2 - 66;

        for (int i = 0; i < BUTTONS.length; i++) {
            String label = BUTTONS[i][0];
            String cmd = BUTTONS[i][1];
            int col = i % 2, row = i / 2;
            addDrawableChild(ButtonWidget.builder(Text.literal(label), b -> {
                ClientPlayNetworking.send(new FriendCommandPayload(friendId, cmd));
                close();
            }).dimensions(left + col * (bw + gap), top + row * (bh + gap), bw, bh).build());
        }

        addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"), b -> close())
                .dimensions(this.width / 2 - 50, top + 5 * (bh + gap) + 8, 100, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, this.height / 2 - 86, 0xFFFFFF);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}

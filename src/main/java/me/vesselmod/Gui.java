
package me.vesselmod;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class Gui {

    interface Click {
        void on(ServerPlayer player, int button, boolean shift);
    }

    static final int SIZE = 54;

    private final SimpleContainer container = new SimpleContainer(SIZE);
    private final Click[] handlers = new Click[SIZE];
    private final Component title;

    Gui(Component title) {
        this.title = title;
    }

    void set(int slot, ItemStack stack, Click click) {
        container.setItem(slot, stack);
        handlers[slot] = click;
    }

    void clear() {
        container.clearContent();
        Arrays.fill(handlers, null);
    }

    void open(ServerPlayer player) {
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> new Menu(id, inv, this), title));
    }

    static ItemStack item(Item item, ChatFormatting color, String name, String... lore) {
        ItemStack s = new ItemStack(item);
        s.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(st -> st.withItalic(false).withColor(color)));
        if (lore.length > 0) {
            List<Component> lines = new ArrayList<>();
            for (String l : lore) {
                lines.add(Component.literal(l).withStyle(st -> st.withItalic(false).withColor(ChatFormatting.GRAY)));
            }
            s.set(DataComponents.LORE, new ItemLore(lines));
        }
        return s;
    }

    private static final class Menu extends ChestMenu {
        private final Gui gui;

        Menu(int id, Inventory inv, Gui gui) {
            super(MenuType.GENERIC_9x6, id, inv, gui.container, 6);
            this.gui = gui;
        }

        @Override
        public void clicked(int slotId, int button, ClickType type, Player player) {
            if (slotId >= 0 && slotId < SIZE && player instanceof ServerPlayer sp
                    && (type == ClickType.PICKUP || type == ClickType.QUICK_MOVE)) {
                Click h = gui.handlers[slotId];
                if (h != null) h.on(sp, button, type == ClickType.QUICK_MOVE);
                if (sp.containerMenu != this) return;
            }
            this.sendAllDataToRemote();
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            return ItemStack.EMPTY;
        }
    }
}

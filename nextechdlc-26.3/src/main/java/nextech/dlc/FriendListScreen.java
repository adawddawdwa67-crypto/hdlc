package nextech.dlc;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Manual friend add/remove GUI. Opened on Right Shift (see Nextech.handleKeybinds).
 * Keeps the existing middle-click-on-player friend toggle working as before;
 * this adds a way to add/remove a friend by typed name without needing to
 * look at them in-world.
 *
 * BUILD NOTE: this uses Screen / EditBox / Button / GuiGraphicsExtractor the
 * same way your original 26.2 jar already used GuiGraphicsExtractor for its
 * HUD element, and the 26.2->26.3 primer lists no removal/rename for
 * Screen, EditBox or Button — only additive overloads on GuiGraphicsExtractor.
 * If this fails to compile against your actual 26.3 mappings, the likely
 * cause is a changed Screen#render signature; run
 *   javap -p net/minecraft/client/gui/screens/Screen.class
 * against the mapped 26.3 client jar and adjust the render() override below
 * to match.
 */
public class FriendListScreen extends Screen {
   private EditBox nameField;
   private final List<String> friendsSnapshot = new ArrayList<>();

   protected FriendListScreen() {
      super(Component.literal("NexTech - Friends"));
   }

   @Override
   protected void init() {
      super.init();
      this.friendsSnapshot.clear();
      this.friendsSnapshot.addAll(Nextech.friends);

      int centerX = this.width / 2;
      int fieldY = this.height / 2 - 40;

      this.nameField = new EditBox(this.font, centerX - 100, fieldY, 200, 20, Component.literal("Player name"));
      this.nameField.setMaxLength(32);
      this.addRenderableWidget(this.nameField);
      this.setInitialFocus(this.nameField);

      this.addRenderableWidget(Button.builder(Component.literal("Add friend"), button -> this.addTypedName())
         .bounds(centerX - 100, fieldY + 26, 97, 20)
         .build());

      this.addRenderableWidget(Button.builder(Component.literal("Remove friend"), button -> this.removeTypedName())
         .bounds(centerX + 3, fieldY + 26, 97, 20)
         .build());

      this.addRenderableWidget(Button.builder(Component.literal("Close"), button -> this.onClose())
         .bounds(centerX - 100, fieldY + 52, 200, 20)
         .build());
   }

   private void addTypedName() {
      String name = this.nameField.getValue().trim();
      if (!name.isEmpty() && !Nextech.friends.contains(name)) {
         Nextech.friends.add(name);
         Nextech.sendFriendNotification(name, true);
         this.friendsSnapshot.clear();
         this.friendsSnapshot.addAll(Nextech.friends);
         this.nameField.setValue("");
      }
   }

   private void removeTypedName() {
      String name = this.nameField.getValue().trim();
      if (!name.isEmpty() && Nextech.friends.remove(name)) {
         Nextech.sendFriendNotification(name, false);
         this.friendsSnapshot.clear();
         this.friendsSnapshot.addAll(Nextech.friends);
         this.nameField.setValue("");
      }
   }

   @Override
   public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
      super.extractRenderState(graphics, mouseX, mouseY, partialTick);

      int centerX = this.width / 2;
      graphics.centeredText(this.font, "NexTech - Friend list (Right Shift to toggle)", centerX, this.height / 2 - 70, 16777215);

      int listY = this.height / 2 + 30;
      if (this.friendsSnapshot.isEmpty()) {
         graphics.centeredText(this.font, "(no friends added)", centerX, listY, 8421504);
      } else {
         for (int i = 0; i < this.friendsSnapshot.size() && i < 10; i++) {
            graphics.centeredText(this.font, this.friendsSnapshot.get(i), centerX, listY + i * 12, 16777215);
         }
         if (this.friendsSnapshot.size() > 10) {
            graphics.centeredText(this.font, "... and " + (this.friendsSnapshot.size() - 10) + " more", centerX, listY + 10 * 12, 8421504);
         }
      }
   }

   @Override
   public boolean isPauseScreen() {
      return false;
   }
}


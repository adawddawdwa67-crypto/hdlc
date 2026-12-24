package nextech.dlc;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.EndTick;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.StartTick;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.HitResult.Type;
import net.minecraft.world.phys.Vec3;

/**
 * Ported from Fabric-Mapping-Namespace=official, Fabric-Minecraft-Version=26.2 build
 * (decompiled from nextechdlc-1_0.jar) to Minecraft 26.3.
 *
 * GROUND TRUTH / BUILD-DEPENDENCY NOTES (see end of file javadoc block too):
 *  - 26.3 removed org.lwjgl.glfw.GLFW from the classpath (GLFW -> SDL backend).
 *    All raw GLFW calls (glfwGetKey, glfwGetMouseButton, glfwGetCurrentContext)
 *    are replaced with com.mojang.blaze3d.platform.InputConstants.isKeyDown(int),
 *    which takes an SDL scancode and NO window handle.
 *  - InputConstants.KEY_RSHIFT is confirmed to exist (cited in a real 26.3 port,
 *    LiquidBounce PR #9352). InputConstants.KEY_R, KEY_F12, KEY_DELETE are NOT
 *    individually confirmed by me against an actual 26.3 InputConstants.class —
 *    they follow the same KEY_<NAME> naming convention as KEY_RSHIFT/KEY_M, but
 *    you must validate them on your own build before trusting this code. See
 *    HOW_TO_VERIFY.txt in this project for the exact javap recipe.
 *  - Mouse button numbering changed from GLFW (left=0) to SDL (left=1, middle=2,
 *    right=3) — confirmed via javap in two independent 26.3 ports (deepcharter,
 *    heroic-map-renderer-mod). We avoid raw numbers entirely by reading
 *    Minecraft.getInstance().mouseHandler.isMiddlePressed(), a vanilla field
 *    that is updated by MouseHandler.onPress() regardless of GLFW/SDL backend,
 *    and is valid while no Screen is open (our case, during combat).
 */
public class Nextech implements ClientModInitializer {
   private static final Minecraft mc = Minecraft.getInstance();
   private static final Random random = new Random();
   private static Entity pendingPacketTarget = null;
   private static long pendingPacketTime = 0L;
   private static boolean shouldSendPacket = false;
   private static Entity lastTarget = null;
   private static long lastAttackTime = 0L;
   private static long currentDelay = 50L;
   private static int comboHits = 0;
   private static long lastHitTime = 0L;
   private static int attackCounter = 0;
   private static boolean enabled = false;
   private static final KeyMapping.Category KEY_CATEGORY = KeyMapping.Category.register(
      Identifier.fromNamespaceAndPath("nextechdlc", "main")
   );
   private static KeyMapping toggleTriggerbotKey;
   private static KeyMapping openFriendsKey;
   private static boolean wasMiddleMousePressed = false;
   // NOTE: friends is also mutated from the GUI (FriendListScreen) on the
   // render thread via button callbacks, which on Fabric/vanilla always run
   // on the client thread just like onPress()/tick(), so no extra
   // synchronization is required here.
   static final Set<String> friends = new HashSet<>();
   static Component currentNotification = null;
   static long notificationTime = 0L;
   static final long NOTIFICATION_DURATION = 2000L;
   private static double baseMinDelay = 32.0;
   private static double baseMaxDelay = 78.0;
   private static double delayVariance = 8.0;

   public void onInitializeClient() {
      toggleTriggerbotKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
         "key.nextechdlc.toggle_triggerbot",
         InputConstants.Type.KEYBOARD,
         InputConstants.KEY_R,
         KEY_CATEGORY
      ));
      openFriendsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
         "key.nextechdlc.open_friends",
         InputConstants.Type.KEYBOARD,
         InputConstants.KEY_RSHIFT,
         KEY_CATEGORY
      ));
      this.initializeHud();
      ClientTickEvents.START_CLIENT_TICK.register((StartTick) client -> {
         if (enabled && shouldSendPacket && pendingPacketTarget != null && mc.player != null && mc.gameMode != null) {
            long currentTime = System.currentTimeMillis();
            if (currentTime >= pendingPacketTime) {
               if (isValidTarget(pendingPacketTarget)) {
                  sendPacketAttack(pendingPacketTarget);
               }

               shouldSendPacket = false;
               pendingPacketTarget = null;
            }
         }
      });
      ClientTickEvents.END_CLIENT_TICK.register((EndTick) client -> {
         handleKeybinds(client);
         handleFriendSystemTick(client);
         if (enabled) {
            if (mc.player != null && mc.level != null) {
               if (!isInvalidScreen()) {
                  long currentTime = System.currentTimeMillis();
                  if (currentTime - lastHitTime > 2000L) {
                     comboHits = 0;
                  }

                  if (hasWeaponInMainHand()) {
                     if (!isActivelyUsingItem()) {
                        HitResult hit = mc.hitResult;
                        if (hit != null && hit.getType() == Type.ENTITY) {
                           EntityHitResult entityHit = (EntityHitResult) hit;
                           Entity target = entityHit.getEntity();
                           if (target instanceof Player) {
                              if (isRealPlayer(target)) {
                                 if (!isFriend(((Player) target).getName().getString())) {
                                    if (target instanceof LivingEntity && target.isAlive() && !target.isInvulnerable()) {
                                       double distance = mc.player.distanceTo(target);
                                       if (!(distance > 3.0)) {
                                          if (canHitInCombo(target)) {
                                             if (currentTime - lastAttackTime >= currentDelay) {
                                                if (!shouldSendPacket) {
                                                   float attackStrength = mc.player.getCurrentItemAttackStrengthDelay();
                                                   float requiredStrength = getRequiredCooldown();
                                                   if (!(attackStrength > requiredStrength)) {
                                                      boolean isCritPossible = canCrit();
                                                      boolean isOnGround = mc.player.onGround();
                                                      attackCounter++;
                                                      int position = (attackCounter - 1) % 5;
                                                      if (position < 4) {
                                                         if (isCritPossible) {
                                                            performAttack(target, currentTime);
                                                         } else if (isOnGround && attackStrength >= 0.93F) {
                                                            performAttack(target, currentTime);
                                                         }
                                                      } else if (isOnGround && attackStrength >= 0.98F && distance < 2.5) {
                                                         performAttack(target, currentTime);
                                                      } else if (isCritPossible) {
                                                         performAttack(target, currentTime);
                                                      }
                                                   }
                                                }
                                             }
                                          }
                                       }
                                    }
                                 }
                              }
                           }
                        } else {
                           lastTarget = null;
                        }
                     }
                  }
               }
            }
         }
      });
   }

   private void initializeHud() {
      HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("nextech", "notification"), (graphics, tickDelta) -> {
         if (mc != null && mc.player != null) {
            if (currentNotification != null) {
               long elapsed = System.currentTimeMillis() - notificationTime;
               if (elapsed < NOTIFICATION_DURATION) {
                  this.renderNotification(graphics);
               } else {
                  currentNotification = null;
               }
            }
         }
      });
   }

   private void renderNotification(GuiGraphicsExtractor context) {
      if (mc.player != null) {
         int screenWidth = context.guiWidth();
         int screenHeight = context.guiHeight();
         int x = screenWidth / 2;
         int y = screenHeight - 58;
         context.centeredText(mc.font, currentNotification.getString(), x, y, 16777215);
      }
   }

   private static void sendNotification(boolean enabledNow) {
      // Explicit per request: visible confirmation every time the triggerbot
      // is toggled, not just a HUD color flip.
      currentNotification = enabledNow
         ? Component.literal("TRIGGERBOT: ON").withStyle(ChatFormatting.GREEN)
         : Component.literal("TRIGGERBOT: OFF").withStyle(ChatFormatting.RED);
      notificationTime = System.currentTimeMillis();
   }

   static void sendFriendNotification(String playerName, boolean added) {
      String symbol = added ? "+" : "-";
      String message = symbol + " (" + playerName + ")";
      ChatFormatting color = added ? ChatFormatting.GREEN : ChatFormatting.RED;
      currentNotification = Component.literal(message).withStyle(color);
      notificationTime = System.currentTimeMillis();
   }

   private static void handleKeybinds(Minecraft client) {
      while (toggleTriggerbotKey.consumeClick()) {
         enabled = !enabled;
         sendNotification(enabled);
      }

      while (openFriendsKey.consumeClick()) {
         if (client.gui.screen() == null) {
            client.gui.setScreen(new FriendListScreen());
         }
      }
   }

   private static void handleFriendSystemTick(Minecraft client) {
      if (client.player != null && client.level != null && !isInvalidScreen()) {
         // Vanilla field, backend-independent: set by MouseHandler.onPress()
         // on both the GLFW (<=26.2) and SDL (26.3+) input paths.
         boolean middlePressed = client.mouseHandler.isMiddlePressed();
         if (middlePressed && !wasMiddleMousePressed) {
            HitResult hit = client.hitResult;
            if (hit != null && hit.getType() == Type.ENTITY) {
               EntityHitResult entityHit = (EntityHitResult) hit;
               Entity target = entityHit.getEntity();
               if (target instanceof Player && client.player.distanceTo(target) <= 3.0) {
                  String playerName = ((Player) target).getName().getString();
                  toggleFriend(playerName);
                  boolean isFriendNow = isFriend(playerName);
                  sendFriendNotification(playerName, isFriendNow);
               }
            }
         }

         wasMiddleMousePressed = middlePressed;
      } else {
         wasMiddleMousePressed = false;
      }
   }

   private static boolean isInvalidScreen() {
      try {
         return mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu;
      } catch (Exception var1) {
         return false;
      }
   }

   public static void toggleFriend(String playerName) {
      if (friends.contains(playerName)) {
         friends.remove(playerName);
      } else {
         friends.add(playerName);
      }
   }

   public static boolean isFriend(String playerName) {
      return friends.contains(playerName);
   }

   private static void performAttack(Entity target, long currentTime) {
      if (mc.player != null) {
         pendingPacketTarget = target;
         pendingPacketTime = currentTime;
         shouldSendPacket = true;
         if (target == lastTarget && currentTime - lastHitTime < 1000L) {
            comboHits++;
         } else {
            comboHits = 1;
         }

         lastTarget = target;
         lastHitTime = currentTime;
         lastAttackTime = currentTime;
         updateRandomDelay();
      }
   }

   private static void sendPacketAttack(Entity target) {
      if (mc.player != null && mc.gameMode != null) {
         try {
            boolean wasSprinting = mc.player.isSprinting();
            mc.gameMode.attack(mc.player, target);
            mc.player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
            if (wasSprinting) {
               mc.player.setSprinting(true);
            }
         } catch (Exception var2) {
         }
      }
   }

   private static boolean isValidTarget(Entity target) {
      if (target == null) {
         return false;
      } else if (!(target instanceof LivingEntity living)) {
         return false;
      } else if (!living.isAlive() || living.isInvulnerable()) {
         return false;
      } else if (mc.player == null) {
         return false;
      } else {
         double distance = mc.player.distanceTo(target);
         return distance <= 3.5;
      }
   }

   private static boolean isRealPlayer(Entity entity) {
      try {
         if (!(entity instanceof Player player)) {
            return false;
         } else {
            return player.getGameProfile() == null ? false : !player.isSpectator() && !player.getAbilities().instabuild;
         }
      } catch (Exception var2) {
         return false;
      }
   }

   private static boolean canHitInCombo(Entity target) {
      if (mc.player == null) {
         return true;
      } else {
         Vec3 playerVel = mc.player.getDeltaMovement();
         Vec3 targetVel = target.getDeltaMovement();
         boolean playerMoving = playerVel.horizontalDistance() > 0.01;
         boolean targetMoving = targetVel.horizontalDistance() > 0.01;
         if (!playerMoving && !targetMoving) {
            return true;
         } else {
            if (playerMoving || targetMoving) {
               double relativeSpeed = Math.abs(playerVel.horizontalDistance() - targetVel.horizontalDistance());
               if (relativeSpeed > 0.3) {
                  return mc.player.getCurrentItemAttackStrengthDelay() >= 0.95F;
               }
            }

            return true;
         }
      }
   }

   private static float getRequiredCooldown() {
      if (isMaceInHand()) {
         return 0.1F - random.nextFloat() * 0.03F;
      } else if (comboHits > 0) {
         return comboHits >= 3 ? 0.12F - random.nextFloat() * 0.03F : 0.11F - random.nextFloat() * 0.03F;
      } else {
         return 0.12F - random.nextFloat() * 0.04F;
      }
   }

   private static boolean hasWeaponInMainHand() {
      if (mc.player == null) {
         return false;
      } else {
         ItemStack mainHand = mc.player.getMainHandItem();
         if (mainHand.isEmpty()) {
            return false;
         } else {
            Item item = mainHand.getItem();
            String itemName = item.toString().toLowerCase();
            boolean isMace = itemName.contains("mace");
            boolean isSword = itemName.contains("sword");
            boolean isAxe = itemName.contains("axe");
            return item instanceof TridentItem || isMace || isSword || isAxe;
         }
      }
   }

   private static boolean isMaceInHand() {
      if (mc.player == null) {
         return false;
      } else {
         ItemStack mainHand = mc.player.getMainHandItem();
         return mainHand.isEmpty() ? false : mainHand.getItem().toString().toLowerCase().contains("mace");
      }
   }

   private static boolean isActivelyUsingItem() {
      if (mc.player == null) {
         return false;
      } else {
         if (mc.player.isUsingItem()) {
            ItemStack usingStack = mc.player.getItemInHand(mc.player.getUsedItemHand());
            Item usingItem = usingStack.getItem();
            if (usingItem.components().has(DataComponents.CONSUMABLE)
               || usingItem instanceof ShieldItem
               || usingItem instanceof BowItem
               || usingItem instanceof CrossbowItem
               || usingItem instanceof TridentItem
               || usingItem instanceof FishingRodItem) {
               return true;
            }
         }

         return false;
      }
   }

   private static boolean canCrit() {
      if (mc.player == null) {
         return false;
      } else if (!mc.player.onGround() && !mc.player.isInWater() && !mc.player.isInLava() && !mc.player.onClimbable() && !mc.player.isPassenger()) {
         double velocityY = mc.player.getDeltaMovement().y;
         if (velocityY >= 0.0) {
            return false;
         } else {
            double fallSpeed = Math.abs(velocityY);
            return isMaceInHand() ? fallSpeed >= 0.15 && fallSpeed <= 4.0 : fallSpeed >= 0.12 && fallSpeed <= 1.3;
         }
      } else {
         return false;
      }
   }

   private static void updateRandomDelay() {
      double variance = (random.nextDouble() - 0.5) * 2.0 * delayVariance;
      double minDelay = baseMinDelay + variance;
      double maxDelay = baseMaxDelay + variance;
      if (minDelay > maxDelay) {
         double temp = minDelay;
         minDelay = maxDelay;
         maxDelay = temp;
      }

      currentDelay = (long) (minDelay + random.nextDouble() * (maxDelay - minDelay));
      if (random.nextDouble() < 0.15) {
         currentDelay = currentDelay + (long) (random.nextDouble() * 12.0);
      }

      if (currentDelay < 25L) {
         currentDelay = 25L;
      }

      baseMinDelay = 32.0 + (random.nextDouble() - 0.5) * 4.0;
      baseMaxDelay = 78.0 + (random.nextDouble() - 0.5) * 6.0;
   }
}

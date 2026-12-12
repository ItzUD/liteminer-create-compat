package com.itzud.createliteminercompat;

import com.iamkaf.liteminer.Liteminer;
import com.iamkaf.liteminer.LiteminerPlayerState;
import com.iamkaf.liteminer.api.LiteminerApi;
import com.iamkaf.liteminer.api.shape.LiteminerShape;
import com.mojang.logging.LogUtils;
import com.simibubi.create.AllItems;
import com.simibubi.create.AllRecipeTypes;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.content.kinetics.deployer.ManualApplicationRecipe;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.items.wrapper.RecipeWrapper;

import org.slf4j.Logger;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Applies Create's wrench and manual application (item application) interactions to every
 * block in the player's current Liteminer selection.
 *
 * <p>Each extra block is "clicked" by posting a synthetic {@link PlayerInteractEvent.RightClickBlock},
 * so claim and protection mods get a chance to cancel it exactly as they would for a real click,
 * and Create's own handlers do the actual work.</p>
 */
public final class LiteminerCreateHandler {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final TagKey<Block> WRENCH_PICKUP = TagKey.create(
            Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath("create", "wrench_pickup")
    );

    /** Set while we post our own synthetic click events, so our listeners ignore them. */
    private static boolean replaying;

    private LiteminerCreateHandler() {}

    // =====================================================
    // CREATE WRENCH COMPATIBILITY
    // =====================================================

    static void onWrenchRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (replaying || !(event.getEntity() instanceof ServerPlayer player) || player instanceof FakePlayer) {
            return;
        }

        Level level = player.level();
        InteractionHand hand = event.getHand();
        ItemStack held = player.getItemInHand(hand);

        if (!isWrench(held) || !player.mayBuild()) {
            return;
        }

        Optional<LiteminerShape> shape = activeShape(player);
        if (shape.isEmpty()) {
            return;
        }

        BlockPos origin = event.getPos().immutable();
        boolean sneaking = player.isShiftKeyDown();

        if (!isSupportedWrenchTarget(held, level.getBlockState(origin), sneaking)) {
            // Let the normal single-block interaction happen (e.g. clicking a non-Create block).
            return;
        }

        Direction face = event.getFace() == null ? Direction.UP : event.getFace();
        List<BlockPos> extra = selection(shape.get(), level, player, origin);

        // We handle the origin ourselves together with the rest of the selection.
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);

        /*
         * Sneak-wrenching posts a BlockEvent.BreakEvent; with the Liteminer key held,
         * Liteminer would treat that as a veinmine. Turn it off while we work.
         */
        LiteminerPlayerState state = Liteminer.instance == null ? null : Liteminer.instance.getPlayerState(player);
        boolean wasActive = state != null && state.getKeymappingState();
        if (state != null) {
            state.setKeymappingState(false);
        }

        int processed = 0;
        try {
            // The origin was already authorised by the real click event.
            if (useWrench(player, hand, origin, face).consumesAction()) {
                processed++;
            }

            for (BlockPos pos : extra) {
                if (player.isRemoved()) {
                    break;
                }

                ItemStack current = player.getItemInHand(hand);
                if (!isWrench(current)) {
                    break;
                }

                if (!canTouch(level, player, pos, face, current)
                        || !isSupportedWrenchTarget(current, level.getBlockState(pos), sneaking)) {
                    continue;
                }

                PlayerInteractEvent.RightClickBlock replay = replayClick(player, hand, pos, face);
                if (replay.isCanceled()) {
                    // Someone else handled (or denied) this block, e.g. a claim mod.
                    if (replay.getCancellationResult().consumesAction()) {
                        processed++;
                    }
                    continue;
                }
                if (replay.getUseItem().isFalse()) {
                    continue;
                }

                if (useWrench(player, hand, pos, face).consumesAction()) {
                    processed++;
                }
            }
        } finally {
            if (state != null) {
                state.setKeymappingState(wasActive);
            }
        }

        LOGGER.debug("Create wrench selection at {}: {} extra positions, {} processed", origin, extra.size(), processed);
    }

    private static boolean isWrench(ItemStack stack) {
        return !stack.isEmpty() && (AllItems.WRENCH.isIn(stack) || stack.is(Tags.Items.TOOLS_WRENCH));
    }

    private static boolean isSupportedWrenchTarget(ItemStack wrench, BlockState state, boolean sneaking) {
        if (state.isAir()) {
            return false;
        }
        if (state.getBlock() instanceof IWrenchable) {
            return true;
        }
        // Picking up non-Create blocks (wrench_pickup tag) is a feature of Create's own wrench only.
        return sneaking && AllItems.WRENCH.isIn(wrench) && state.is(WRENCH_PICKUP);
    }

    private static InteractionResult useWrench(ServerPlayer player, InteractionHand hand, BlockPos pos, Direction face) {
        ItemStack stack = player.getItemInHand(hand);
        UseOnContext context = new UseOnContext(player, hand, hitAt(pos, face));

        if (AllItems.WRENCH.isIn(stack)) {
            // Item#useOn (not ItemStack#useOn) so Liteminer's own interaction hook is not re-triggered.
            return stack.getItem().useOn(context);
        }

        // Other mods' wrenches: mirror Create's WrenchEventHandler for IWrenchable blocks.
        BlockState state = player.level().getBlockState(pos);
        if (state.getBlock() instanceof IWrenchable actor) {
            return player.isShiftKeyDown()
                    ? actor.onSneakWrenched(state, context)
                    : actor.onWrenched(state, context);
        }
        return InteractionResult.PASS;
    }

    // =====================================================
    // MANUAL APPLICATION COMPATIBILITY
    // =====================================================

    static void onManualApplicationRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (replaying || !(event.getEntity() instanceof ServerPlayer player) || player instanceof FakePlayer) {
            return;
        }

        Level level = player.level();
        InteractionHand hand = event.getHand();
        ItemStack held = player.getItemInHand(hand);

        if (held.isEmpty() || isWrench(held) || !player.mayBuild()) {
            return;
        }

        Optional<LiteminerShape> shape = activeShape(player);
        if (shape.isEmpty()) {
            return;
        }

        BlockPos origin = event.getPos().immutable();

        // Only spread the click if the clicked block itself is a valid manual application.
        if (findRecipe(level, level.getBlockState(origin), held).isEmpty()) {
            return;
        }

        Direction face = event.getFace() == null ? Direction.UP : event.getFace();
        List<BlockPos> extra = selection(shape.get(), level, player, origin);

        int applied = 0;

        for (BlockPos pos : extra) {
            if (player.isRemoved()) {
                break;
            }

            ItemStack current = player.getItemInHand(hand);
            if (current.isEmpty()) {
                break;
            }
            if (!canTouch(level, player, pos, face, current)) {
                continue;
            }

            Optional<ManualApplicationRecipe> recipe = findRecipe(level, level.getBlockState(pos), current);
            if (recipe.isEmpty()) {
                continue;
            }

            // Always keep one use of the held item for the origin block, which Create
            // processes after us when this event continues down the bus.
            if (!hasUseToSpare(player, current, recipe.get())) {
                break;
            }

            PlayerInteractEvent.RightClickBlock replay = replayClick(player, hand, pos, face);
            if (replay.isCanceled() && replay.getCancellationResult().consumesAction()) {
                applied++;
            }
        }

        LOGGER.debug("Create manual application at {}: {} candidates, {} applications", origin, extra.size(), applied);
        // The original event is left untouched: Create applies the origin block itself.
    }

    /** True if using the held item once more still leaves at least one use for the origin block. */
    private static boolean hasUseToSpare(ServerPlayer player, ItemStack stack, ManualApplicationRecipe recipe) {
        if (player.isCreative() || recipe.shouldKeepHeldItem() || stack.has(DataComponents.UNBREAKABLE)) {
            return true;
        }
        if (stack.isDamageableItem()) {
            // Create damages tools by 1 per application instead of consuming them.
            return stack.getMaxDamage() - stack.getDamageValue() > 1;
        }
        return stack.getCount() > 1;
    }

    /** Finds any registered manual application recipe (including other mods') for this block and item. */
    @SuppressWarnings("unchecked")
    private static Optional<ManualApplicationRecipe> findRecipe(Level level, BlockState state, ItemStack held) {
        if (held.isEmpty() || state.isAir()) {
            return Optional.empty();
        }

        RecipeType<Recipe<RecipeWrapper>> type =
                (RecipeType<Recipe<RecipeWrapper>>) (RecipeType<?>) AllRecipeTypes.ITEM_APPLICATION.getType();

        return level.getRecipeManager()
                .getAllRecipesFor(type)
                .stream()
                .map(holder -> holder.value())
                .filter(ManualApplicationRecipe.class::isInstance)
                .map(ManualApplicationRecipe.class::cast)
                .filter(recipe -> recipe.testBlock(state) && recipe.getRequiredHeldItem().test(held))
                .findFirst();
    }

    // =====================================================
    // HELPERS
    // =====================================================

    /** The player's Liteminer shape, if Liteminer is loaded and its key is currently held. */
    private static Optional<LiteminerShape> activeShape(ServerPlayer player) {
        if (Liteminer.instance == null || !LiteminerApi.isVeinmining(player)) {
            return Optional.empty();
        }
        return LiteminerApi.getSelectedShape(player);
    }

    /**
     * The selected blocks other than the origin, nearest first, capped at Liteminer's block limit
     * (the origin counts towards that limit).
     */
    private static List<BlockPos> selection(LiteminerShape shape, Level level, ServerPlayer player, BlockPos origin) {
        int limit = Math.max(0, LiteminerApi.getBlockLimit() - 1);

        return shape.walk(level, player, origin)
                .stream()
                .map(BlockPos::immutable)
                .filter(pos -> !pos.equals(origin))
                .distinct()
                .filter(level::hasChunkAt)
                .sorted(Comparator.comparingInt(pos -> pos.distManhattan(origin)))
                .limit(limit)
                .toList();
    }

    /** Vanilla-level permission checks: spawn protection, world border, adventure mode. */
    private static boolean canTouch(Level level, ServerPlayer player, BlockPos pos, Direction face, ItemStack stack) {
        return level.mayInteract(player, pos) && player.mayUseItemAt(pos, face, stack);
    }

    /**
     * Posts a right-click on {@code pos} as if the player had clicked it, so protection mods can
     * veto it and Create's handlers can react. Our own listeners ignore it.
     */
    private static PlayerInteractEvent.RightClickBlock replayClick(
            ServerPlayer player, InteractionHand hand, BlockPos pos, Direction face) {
        PlayerInteractEvent.RightClickBlock replay =
                new PlayerInteractEvent.RightClickBlock(player, hand, pos, hitAt(pos, face));
        replaying = true;
        try {
            NeoForge.EVENT_BUS.post(replay);
        } finally {
            replaying = false;
        }
        return replay;
    }

    private static BlockHitResult hitAt(BlockPos pos, Direction face) {
        Vec3 hit = Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(face.getNormal()).scale(0.5));
        return new BlockHitResult(hit, face, pos, false);
    }
}

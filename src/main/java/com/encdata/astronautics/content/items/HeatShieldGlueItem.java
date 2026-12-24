package com.encdata.astronautics.content.items;

import com.encdata.astronautics.Astronautics;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.simulated_team.simulated.index.SimSoundEvents;
import io.netty.buffer.ByteBuf;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

@EventBusSubscriber(modid = Astronautics.MOD_ID)
public final class HeatShieldGlueItem extends Item {
    public static final int MAX_SIZE = 48;
    private static final String FIRST_CORNER = "AstronauticsGlueCorner";
    private static final String ZONES = "astronautics_heat_shield";

    public HeatShieldGlueItem(Properties properties) {
        super(properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        return super.getName(stack).copy().withStyle(ChatFormatting.DARK_PURPLE);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.astronautics.heat_shield_glue.description",
                Component.literal("Sable").withStyle(ChatFormatting.GOLD),
                Component.literal("reentry heat").withStyle(ChatFormatting.DARK_PURPLE)));
    }

    public static ItemStack held(Player player) {
        if (player.getMainHandItem().getItem() instanceof HeatShieldGlueItem) return player.getMainHandItem();
        if (player.getOffhandItem().getItem() instanceof HeatShieldGlueItem) return player.getOffhandItem();
        return null;
    }

    public static BlockPos firstCorner(ItemStack stack) {
        CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return tag.contains(FIRST_CORNER) ? BlockPos.of(tag.getLong(FIRST_CORNER)) : null;
    }

    public static boolean fits(BoundingBox zone) {
        return zone.getXSpan() <= MAX_SIZE && zone.getYSpan() <= MAX_SIZE && zone.getZSpan() <= MAX_SIZE;
    }

    public static List<BoundingBox> zones(ServerSubLevel ship) {
        CompoundTag data = ship.getUserDataTag();
        if (data == null) return List.of();
        ListTag list = data.getList(ZONES, Tag.TAG_INT_ARRAY);
        BlockPos origin = ship.getPlot().getChunkMin().getWorldPosition();
        List<BoundingBox> zones = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            int[] v = list.getIntArray(i);
            if (v.length != 6) continue;
            zones.add(new BoundingBox(v[0], v[1], v[2], v[3], v[4], v[5])
                    .moved(origin.getX(), origin.getY(), origin.getZ()));
        }
        return zones;
    }

    public static boolean protects(List<BoundingBox> zones, BlockPos pos) {
        return zones.stream().anyMatch(zone -> zone.isInside(pos));
    }

    @Override
    public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
        return false;
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;
        if (!(context.getLevel() instanceof ServerLevel level)) return InteractionResult.SUCCESS;
        BlockPos pos = context.getClickedPos();
        BlockPos first = firstCorner(stack);
        if (player.isShiftKeyDown()) {
            setFirstCorner(stack, null);
            return InteractionResult.SUCCESS;
        }
        if (!(Sable.HELPER.getContaining(level, pos) instanceof ServerSubLevel ship)) return InteractionResult.FAIL;
        if (first == null) {
            setFirstCorner(stack, pos);
            playSound(level, pos);
            return InteractionResult.SUCCESS;
        }
        BoundingBox zone = BoundingBox.fromCorners(first, pos);
        if (Sable.HELPER.getContaining(level, first) != ship || !fits(zone)) return InteractionResult.FAIL;
        setFirstCorner(stack, null);
        List<BoundingBox> zones = new ArrayList<>(zones(ship));
        zones.add(zone);
        store(ship, zones);
        playSound(level, pos);
        spawnParticles(level, zone);
        stack.hurtAndBreak(1, player, LivingEntity.getSlotForHand(context.getHand()));
        if (player instanceof ServerPlayer serverPlayer) sync(serverPlayer);
        return InteractionResult.SUCCESS;
    }

    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getAction() != PlayerInteractEvent.LeftClickBlock.Action.START
                || held(event.getEntity()) == null
                || !(event.getLevel() instanceof ServerLevel level)
                || !(Sable.HELPER.getContaining(level, event.getPos()) instanceof ServerSubLevel ship)) return;
        List<BoundingBox> zones = zones(ship);
        List<BoundingBox> kept = new ArrayList<>();
        for (BoundingBox zone : zones) {
            if (!zone.isInside(event.getPos())) {
                kept.add(zone);
                continue;
            }
            level.playSound(null, event.getPos(), SimSoundEvents.HONEY_ADDED.event(), SoundSource.BLOCKS, 0.5f, 0.5f);
            spawnParticles(level, zone);
        }
        if (kept.size() != zones.size()) store(ship, kept);
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && player.tickCount % 10 == 0 && held(player) != null) {
            sync(player);
        }
    }

    private static void sync(ServerPlayer player) {
        List<BoundingBox> nearby = new ArrayList<>();
        BoundingBox3d area = new BoundingBox3d(player.getBoundingBox().inflate(64.0));
        for (SubLevel subLevel : Sable.HELPER.getAllIntersecting(player.level(), area)) {
            if (subLevel instanceof ServerSubLevel ship) nearby.addAll(zones(ship));
        }
        PacketDistributor.sendToPlayer(player, new ZonesPayload(nearby));
    }

    private static void store(ServerSubLevel ship, List<BoundingBox> zones) {
        CompoundTag data = ship.getUserDataTag() == null ? new CompoundTag() : ship.getUserDataTag().copy();
        BlockPos origin = ship.getPlot().getChunkMin().getWorldPosition();
        ListTag list = new ListTag();
        for (BoundingBox zone : zones) {
            BoundingBox local = zone.moved(-origin.getX(), -origin.getY(), -origin.getZ());
            list.add(new IntArrayTag(new int[]{local.minX(), local.minY(), local.minZ(),
                    local.maxX(), local.maxY(), local.maxZ()}));
        }
        data.put(ZONES, list);
        ship.setUserDataTag(data);
    }

    private static void setFirstCorner(ItemStack stack, BlockPos pos) {
        CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (pos == null) tag.remove(FIRST_CORNER);
        else tag.putLong(FIRST_CORNER, pos.asLong());
        CustomData.set(DataComponents.CUSTOM_DATA, stack, tag);
    }

    private static void playSound(ServerLevel level, BlockPos pos) {
        level.playSound(null, pos, SimSoundEvents.HONEY_ADDED.event(), SoundSource.BLOCKS, 0.5f, 0.95f);
        level.playSound(null, pos, SoundEvents.ITEM_FRAME_ADD_ITEM, SoundSource.BLOCKS, 0.75f, 1.0f);
    }

    private static void spawnParticles(ServerLevel level, BoundingBox zone) {
        ItemParticleOption particle = new ItemParticleOption(ParticleTypes.ITEM,
                new ItemStack(Blocks.PURPLE_STAINED_GLASS));
        double[] min = {zone.minX(), zone.minY(), zone.minZ()};
        double[] max = {zone.maxX() + 1, zone.maxY() + 1, zone.maxZ() + 1};
        for (int axis = 0; axis < 3; axis++) {
            for (double t = min[axis]; t <= max[axis]; t += 0.5) {
                for (int corner = 0; corner < 4; corner++) {
                    double[] point = new double[3];
                    point[axis] = t;
                    point[(axis + 1) % 3] = (corner & 1) == 0 ? min[(axis + 1) % 3] : max[(axis + 1) % 3];
                    point[(axis + 2) % 3] = (corner & 2) == 0 ? min[(axis + 2) % 3] : max[(axis + 2) % 3];
                    level.sendParticles(particle, point[0], point[1], point[2], 1, 0, 0, 0, 0);
                }
            }
        }
    }

    public record ZonesPayload(List<BoundingBox> zones) implements CustomPacketPayload {
        public static final Type<ZonesPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "heat_shield_zones"));
        public static final StreamCodec<ByteBuf, ZonesPayload> STREAM_CODEC =
                ByteBufCodecs.fromCodec(BoundingBox.CODEC.listOf()).map(ZonesPayload::new, ZonesPayload::zones);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}

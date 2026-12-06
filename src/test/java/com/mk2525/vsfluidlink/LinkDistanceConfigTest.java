package com.mk2525.vsfluidlink;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.mk2525.vsfluidlink.content.HoseConnector.HoseConnectorBlockEntity;
import com.mk2525.vsfluidlink.util.LinkSelection;
import com.mk2525.vsfluidlink.util.VSLinkUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LinkDistanceConfigTest {
    private static final BlockPos FIRST = BlockPos.ZERO;
    private static final BlockPos SECOND = new BlockPos(15, 0, 0);

    @BeforeAll
    static void bootstrap() {
        TestBootstrap.initialize();
    }

    @AfterEach
    void unload() {
        VsFluidLinkConfig.SERVER_SPEC.setConfig(null);
    }

    private void load(double maxLinkDistance, double linkDisconnectionDistance) {
        var config = CommentedConfig.inMemory();
        VsFluidLinkConfig.SERVER_SPEC.correct(config);
        config.set("general.maxLinkDistance", maxLinkDistance);
        config.set("general.linkDisconnectionDistance", linkDisconnectionDistance);
        VsFluidLinkConfig.SERVER_SPEC.setConfig(config);
    }

    @Test
    void defaultsUseTenBlocksForLinkAndDisconnectionDistances() {
        VsFluidLinkConfig.SERVER_SPEC.setConfig(null);
        assertEquals(10.0, VsFluidLinkConfig.maxLinkDistance());
        assertEquals(10.0, VsFluidLinkConfig.linkDisconnectionDistance());

        var config = CommentedConfig.inMemory();
        VsFluidLinkConfig.SERVER_SPEC.correct(config);
        assertEquals(10.0, (double) config.get("general.maxLinkDistance"));
        assertEquals(10.0, (double) config.get("general.linkDisconnectionDistance"));
    }

    @Test
    void configuredLinkAndDisconnectionDistancesAreIndependent() {
        load(16.0, 32.0);
        assertEquals(16.0, VsFluidLinkConfig.maxLinkDistance());
        assertEquals(32.0, VsFluidLinkConfig.linkDisconnectionDistance());

        load(5.0, 12.0);
        assertEquals(5.0, VsFluidLinkConfig.maxLinkDistance());
        assertEquals(12.0, VsFluidLinkConfig.linkDisconnectionDistance());
    }

    @ParameterizedTest
    @CsvSource({
        "HoseConnector.HoseConnectorBlock, HoseConnector.HoseConnectorBlockEntity, hose_connector",
        "ElectricWireConnector.ElectricWireConnectorBlock, ElectricWireConnector.ElectricWireConnectorBlockEntity, electric_wire_connector",
        "ItemHoseConnecotor.ItemHoseConnectorBlock, ItemHoseConnecotor.ItemHoseConnectorBlockEntity, item_hose_connector",
        "ChainConnector.ChainConnectorBlock, ChainConnector.ChainConnectorBlockEntity, chain_connector"
    })
    void manualLinkingRespectsConfiguredMaxLinkDistance(String blockName, String entityName, String channel) throws Exception {
        var level = mock(Level.class);
        var player = mock(Player.class);
        when(player.level()).thenReturn(level);
        when(player.getUUID()).thenReturn(java.util.UUID.randomUUID());
        when(player.getItemInHand(InteractionHand.MAIN_HAND)).thenReturn(ItemStack.EMPTY);
        when(level.isLoaded(any())).thenReturn(true);

        var entityType = Class.forName("com.mk2525.vsfluidlink.content." + entityName).asSubclass(BlockEntity.class);
        var first = mock(entityType);
        var second = mock(entityType);
        when(level.getBlockEntity(FIRST)).thenReturn(first);
        when(level.getBlockEntity(SECOND)).thenReturn(second);

        var blockType = Class.forName("com.mk2525.vsfluidlink.content." + blockName);
        var block = mock(blockType, CALLS_REAL_METHODS);
        var use = blockType.getMethod("use", BlockState.class, Level.class, BlockPos.class, Player.class,
                InteractionHand.class, BlockHitResult.class);

        try (var spatial = mockStatic(VSLinkUtil.class)) {
            spatial.when(() -> VSLinkUtil.getShipId(eq(level), any(BlockPos.class))).thenReturn(null);
            spatial.when(() -> VSLinkUtil.getWorldPos(eq(level), any(BlockPos.class)))
                    .thenAnswer(call -> Vec3.atCenterOf(call.getArgument(1)));

            load(14.0, 30.0);
            assertEquals(InteractionResult.SUCCESS, use.invoke(block, null, level, FIRST, player, InteractionHand.MAIN_HAND, null));
            assertEquals(InteractionResult.SUCCESS, use.invoke(block, null, level, SECOND, player, InteractionHand.MAIN_HAND, null));
            verify(player).displayClientMessage(Component.translatable("vsfluidlink.message.distance_too_far"), true);
            var setTargetPos = entityType.getMethod("setTargetPos", BlockPos.class);
            setTargetPos.invoke(verify(first, never()), new Object[]{any()});
            setTargetPos.invoke(verify(second, never()), new Object[]{any()});
            assertNull(LinkSelection.get(player, channel));

            clearInvocations(player, first, second);
            load(15.0, 10.0);
            assertEquals(InteractionResult.SUCCESS, use.invoke(block, null, level, FIRST, player, InteractionHand.MAIN_HAND, null));
            assertEquals(InteractionResult.SUCCESS, use.invoke(block, null, level, SECOND, player, InteractionHand.MAIN_HAND, null));
            entityType.getMethod("setTargetPos", BlockPos.class).invoke(verify(first), SECOND);
            entityType.getMethod("setTargetPos", BlockPos.class).invoke(verify(second), FIRST);
            assertNull(LinkSelection.get(player, channel));
        } finally {
            LinkSelection.clear(player, channel);
        }
    }

    @Test
    void connectedHoseMaintainsLinkUpToLinkDisconnectionDistanceAndBreaksBeyondIt() {
        load(5.0, 20.0);
        var level = mock(Level.class);
        when(level.getGameTime()).thenReturn(1L);
        var state = Blocks.CHEST.defaultBlockState();

        var first = new HoseConnectorBlockEntity(BlockEntityType.CHEST, FIRST, state);
        var second = new HoseConnectorBlockEntity(BlockEntityType.CHEST, SECOND, state);
        first.setLevel(level);
        second.setLevel(level);
        first.setTargetPos(SECOND);
        second.setTargetPos(FIRST);
        when(level.getBlockEntity(FIRST)).thenReturn(first);
        when(level.getBlockEntity(SECOND)).thenReturn(second);

        try (var spatial = mockStatic(VSLinkUtil.class)) {
            spatial.when(() -> VSLinkUtil.findReciprocalLink(eq(level), eq(FIRST), eq(SECOND),
                    eq(HoseConnectorBlockEntity.class), any())).thenReturn(second);
            spatial.when(() -> VSLinkUtil.getWorldPos(level, FIRST)).thenReturn(new Vec3(0.5, 0.5, 0.5));
            spatial.when(() -> VSLinkUtil.getWorldPos(level, SECOND)).thenReturn(new Vec3(20.5, 0.5, 0.5));

            HoseConnectorBlockEntity.tick(level, FIRST, state, first);
            assertEquals(SECOND, first.getTargetPos());
            assertEquals(FIRST, second.getTargetPos());

            when(level.getGameTime()).thenReturn(2L);
            spatial.when(() -> VSLinkUtil.getWorldPos(level, SECOND)).thenReturn(new Vec3(20.6, 0.5, 0.5));
            HoseConnectorBlockEntity.tick(level, FIRST, state, first);
            assertNull(first.getTargetPos());
            assertNull(second.getTargetPos());
        }
    }
}

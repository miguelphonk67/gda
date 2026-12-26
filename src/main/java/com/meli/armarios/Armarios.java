package com.meli.armarios;

import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.util.ArrayList;
import java.util.List;

@Mod("armarios")
public class Armarios {
    private static final org.slf4j.Logger LOG = com.mojang.logging.LogUtils.getLogger();
    static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, "armarios");
    static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, "armarios");
    static final RegistryObject<Block> ARMARIO = BLOCKS.register("armario", ArmarioBlock::new);
    static final RegistryObject<Item> ITEM = ITEMS.register("armario", () -> new BlockItem(ARMARIO.get(), new Item.Properties()));

    public Armarios() {
        var bus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(bus);
        ITEMS.register(bus);
        bus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) e.accept(ITEM);
        });
        MinecraftForge.EVENT_BUS.addListener(this::commands);
        MinecraftForge.EVENT_BUS.addListener(this::chunkLoad);
    }

    // Registra armarios puestos con WorldEdit, Axiom o schematics
    private void chunkLoad(ChunkEvent.Load e) {
        if (!(e.getLevel() instanceof ServerLevel level) || !(e.getChunk() instanceof LevelChunk chunk)) return;
        List<BlockPos> found = scan(chunk);
        if (!found.isEmpty()) level.getServer().execute(() -> register(level, found));
    }

    private static void register(ServerLevel level, List<BlockPos> found) {
        ArmarioData data = ArmarioData.get(level);
        for (BlockPos pos : found) if (data.all.add(pos.asLong())) data.setDirty();
    }

    private static List<BlockPos> scan(LevelChunk chunk) {
        List<BlockPos> found = new ArrayList<>();
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection sec = sections[i];
            if (sec.hasOnlyAir() || !sec.maybeHas(s -> s.is(ARMARIO.get()))) continue;
            int baseY = SectionPos.sectionToBlockCoord(chunk.getMinSection() + i);
            for (int x = 0; x < 16; x++)
                for (int y = 0; y < 16; y++)
                    for (int z = 0; z < 16; z++) {
                        BlockState s = sec.getBlockState(x, y, z);
                        if (s.is(ARMARIO.get()) && s.getValue(ArmarioBlock.PART) == 0)
                            found.add(new BlockPos(chunk.getPos().getMinBlockX() + x, baseY + y, chunk.getPos().getMinBlockZ() + z));
                    }
        }
        return found;
    }

    private void commands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("armarios")
            .requires(s -> s.hasPermission(2))
            .then(Commands.literal("interact")
                .then(Commands.literal("enable").executes(c -> interact(c, true)))
                .then(Commands.literal("disable").executes(c -> interact(c, false))))
            .then(Commands.literal("prender").executes(Armarios::prender))
            .then(Commands.literal("reset").executes(Armarios::reset)));
    }

    private static int interact(CommandContext<CommandSourceStack> c, boolean on) {
        ArmarioData data = ArmarioData.get(c.getSource().getLevel());
        data.interact = on;
        data.setDirty();
        return 1;
    }

    // Enciende UN armario al azar (de cualquier mundo) que esté apagado y sin usar
    private static int prender(CommandContext<CommandSourceStack> c) {
        List<ServerLevel> levels = new ArrayList<>();
        List<BlockPos> libres = new ArrayList<>();
        int total = 0, usados = 0;
        for (ServerLevel level : c.getSource().getServer().getAllLevels()) {
            // busca en los chunks cargados alrededor de cada jugador
            for (ServerPlayer p : level.players())
                for (int x = -8; x <= 8; x++)
                    for (int z = -8; z <= 8; z++) {
                        LevelChunk chunk = level.getChunkSource().getChunkNow(p.chunkPosition().x + x, p.chunkPosition().z + z);
                        if (chunk != null) register(level, scan(chunk));
                    }
            ArmarioData data = ArmarioData.get(level);
            total += data.all.size();
            usados += data.used.size();
            for (long l : data.all) {
                if (data.used.contains(l)) continue;
                BlockPos pos = BlockPos.of(l);
                BlockState state = level.getBlockState(pos);
                if (state.is(ARMARIO.get()) && !state.getValue(ArmarioBlock.LIT)) {
                    levels.add(level);
                    libres.add(pos);
                }
            }
        }
        // solo en la consola del server, nada en chat
        LOG.info("prender: registrados={} usados={} disponibles={}", total, usados, libres.size());
        if (libres.isEmpty()) return 0;

        int i = c.getSource().getLevel().random.nextInt(libres.size());
        ServerLevel level = levels.get(i);
        BlockPos pos = libres.get(i);
        ArmarioBlock.setLit(level, pos, level.getBlockState(pos), true);
        for (ServerPlayer p : level.players())
            level.sendParticles(p, ParticleTypes.WAX_OFF, true, pos.getX() + .5, pos.getY() + 1, pos.getZ() + .5, 60, .8, 1, .8, .1);
        LOG.info("prender: encendido en {} {}", level.dimension().location(), pos.toShortString());
        return 1;
    }

    // Apaga todos y libera los ya usados (para la siguiente ronda)
    private static int reset(CommandContext<CommandSourceStack> c) {
        for (ServerLevel level : c.getSource().getServer().getAllLevels()) {
            ArmarioData data = ArmarioData.get(level);
            for (long l : data.all) {
                BlockPos pos = BlockPos.of(l);
                BlockState state = level.getBlockState(pos);
                if (state.is(ARMARIO.get()) && state.getValue(ArmarioBlock.LIT))
                    ArmarioBlock.setLit(level, pos, state, false);
            }
            data.used.clear();
            data.setDirty();
        }
        return 1;
    }
}

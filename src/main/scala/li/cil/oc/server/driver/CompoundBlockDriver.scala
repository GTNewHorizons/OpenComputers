package li.cil.oc.server.driver

import com.google.common.base.Strings
import li.cil.oc.api.driver
import li.cil.oc.api.driver.NamedBlock
import li.cil.oc.api.network.ManagedEnvironment
import net.minecraft.block.Block
import net.minecraft.inventory.IInventory
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraft.tileentity.TileEntity
import net.minecraft.world.World
import net.minecraftforge.common.util.ForgeDirection

// TODO Remove blocks in OC 1.7.
class CompoundBlockDriver(val sidedBlocks: Array[driver.SidedBlock], val blocks: Array[driver.Block]) extends driver.SidedBlock {
  override def createEnvironment(world: World, x: Int, y: Int, z: Int, side: ForgeDirection) = {
    val list = sidedBlocks.map {
      driver => Option(driver.createEnvironment(world, x, y, z, side)) match {
        case Some(environment) => (driver.getClass.getName, environment)
        case _ => null
      }
    } ++ blocks.map {
      driver => Option(driver.createEnvironment(world, x, y, z)) match {
        case Some(environment) => (driver.getClass.getName, environment)
        case _ => null
      }
    } filter (_ != null)
    if (list.isEmpty) null
    else new CompoundBlockEnvironment(cleanName(tryGetName(world, x, y, z, list.map(_._2))), list: _*)
  }

  override def worksWith(world: World, x: Int, y: Int, z: Int, side: ForgeDirection) = sidedBlocks.forall(_.worksWith(world, x, y, z, side)) && blocks.forall(_.worksWith(world, x, y, z))

  override def equals(obj: Any) = obj match {
    case multi: CompoundBlockDriver if multi.sidedBlocks.length == sidedBlocks.length && multi.blocks.length == blocks.length => sidedBlocks.intersect(multi.sidedBlocks).length == sidedBlocks.length && blocks.intersect(multi.blocks).length == blocks.length
    case _ => false
  }

  private def tryGetName(world: World, x: Int, y: Int, z: Int, environments: Seq[ManagedEnvironment]): String = {
    environments.collect {
      case named: NamedBlock => named
    }.sortBy(_.priority).lastOption match {
      case Some(named) => return named.preferredName
      case _ => // No preferred name.
    }
    try world.getTileEntity(x, y, z) match {
      case inventory: IInventory if !Strings.isNullOrEmpty(inventory.getInventoryName) && !hasNonAsciiLetters(inventory.getInventoryName) => return inventory.getInventoryName.stripPrefix("container.")
    } catch {
      case _: Throwable =>
    }
    try {
      val block = world.getBlock(x, y, z)
      val stack = try Option(block.getPickBlock(null, world, x, y, z)) catch {
        case _: Throwable =>
          if (Item.getItemFromBlock(block) != null) {
            Some(new ItemStack(block, 1, block.getDamageValue(world, x, y, z)))
          }
          else None
      }
      if (stack.isDefined) {
        val key = Block.blockRegistry.getNameForObject(block) + ":" + stack.get.getItemDamage
        return englishNames.getOrElse(key, stack.get.getUnlocalizedName.stripPrefix("tile."))
      }
    } catch {
      case _: Throwable =>
    }
    try world.getTileEntity(x, y, z) match {
      case tileEntity: TileEntity =>
        return TileEntity.classToNameMap.get(tileEntity.getClass).asInstanceOf[String]
    } catch {
      case _: Throwable =>
    }
    "component"
  }

  // Some inventories return a translated title as their name. cleanName replaces every non-ASCII letter with an
  // underscore, so in e.g. Chinese such a title becomes "____"; the title is skipped in that case.
  private def hasNonAsciiLetters(name: String) = name.exists(c => c > 127 && Character.isLetter(c))

  // Component names the blocks below get from their title in English, used when that title is translated so that
  // programs work in any language. Keyed by registry name and item damage; other blocks use their block name.
  private lazy val englishNames = Map(
    "Automagy:blockVisReader:0" -> "vis_reader",
    "BuildCraft|Silicon:laserTableBlock:0" -> "assembly_table",
    "BuildCraft|Silicon:laserTableBlock:1" -> "advanced_crafting_table",
    "BuildCraft|Silicon:laserTableBlock:2" -> "integration_table",
    "BuildCraft|Silicon:laserTableBlock:3" -> "charging_table",
    "BuildCraft|Silicon:laserTableBlock:4" -> "programming_table",
    "BuildCraft|Silicon:laserTableBlock:5" -> "stamping_table",
    "compactkineticgenerators:BlockCkg:10" -> "high_kinetic_generator",
    "compactkineticgenerators:BlockCkg:11" -> "extreme_kinetic_generator",
    "compactkineticgenerators:BlockCkg:8" -> "low_kinetic_generator",
    "compactkineticgenerators:BlockCkg:9" -> "medium_kinetic_generator",
    "DraconicEvolution:draconiumChest:0" -> "draconic_chest",
    "GalacticraftAmunRa:tile.machines2:0" -> "rocket_engine",
    "GalacticraftAmunRa:tile.machines2:1" -> "ion_thruster",
    "GalacticraftAmunRa:tile.machines3:1" -> "artificial_gravity_generator",
    "GalacticraftAmunRa:tile.machines4:1" -> "hydroponics_unit",
    "GalacticraftCore:tile.cargo:0" -> "cargo_loader",
    "GalacticraftCore:tile.cargo:4" -> "cargo_unloader",
    "GalacticraftCore:tile.distributor:0" -> "oxygen_distributor",
    "GalacticraftCore:tile.fuelLoader:0" -> "fuel_loader",
    "GalacticraftCore:tile.machine2:8" -> "oxygen_storage_module",
    "GalacticraftCore:tile.machineTiered:0" -> "energy_storage_module",
    "GalacticraftCore:tile.machineTiered:8" -> "energy_storage_cluster",
    "GalacticraftCore:tile.oxygenCollector:0" -> "oxygen_collector",
    "GalacticraftCore:tile.oxygenCompressor:0" -> "oxygen_compressor",
    "GalacticraftCore:tile.oxygenCompressor:4" -> "oxygen_decompressor",
    "GalacticraftCore:tile.sealer:0" -> "oxygen_sealer",
    "GalacticraftCore:tile.solar:0" -> "basic_solar_panel",
    "GalacticraftCore:tile.solar:4" -> "advanced_solar_panel",
    "GalacticraftMars:tile.marsMachine:0" -> "terraformer",
    "GalacticraftMars:tile.marsMachine:8" -> "launch_controller",
    "GalacticraftMars:tile.marsMachineT2:4" -> "methane_synthesizer",
    "GalacticraftMars:tile.marsMachineT2:8" -> "water_electrolyzer",
    "GalacticraftMars:tile.telepadShort:0" -> "short_range_telepad",
    "GalaxySpace:oxstoragemoduleT2:0" -> "advanced_oxygen_module",
    "GalaxySpace:solarPanel:0" -> "hybrid_solar_panel",
    "GalaxySpace:solarwindpanel:0" -> "solar_wind_panel",
    "GalaxySpace:storagemoduleT3:0" -> "advanced_energy_cluster",
    "Railcraft:machine.alpha:8" -> "rolling_machine",
    "Railcraft:machine.gamma:10" -> "redstone_flux_loader",
    "Railcraft:machine.gamma:11" -> "redstone_flux_unloader"
  )

  private def cleanName(name: String) = {
    val safeStart = if (name.matches( """^[^a-zA-Z_]""")) "_" + name else name
    val identifier = safeStart.replaceAll( """[^\w_]""", "_").trim
    if (Strings.isNullOrEmpty(identifier)) "component"
    else identifier.toLowerCase
  }
}
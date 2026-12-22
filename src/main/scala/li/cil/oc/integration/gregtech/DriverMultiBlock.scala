package li.cil.oc.integration.gregtech

import gregtech.api.interfaces.tileentity.IGregTechTileEntity
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase
import li.cil.oc.api.driver.SidedBlock
import li.cil.oc.api.machine.{Arguments, Callback, Context}
import li.cil.oc.api.network.ManagedEnvironment
import li.cil.oc.integration.ManagedTileEntityEnvironment
import li.cil.oc.util.ResultWrapper.result
import net.minecraft.world.World
import net.minecraftforge.common.util.ForgeDirection

object DriverMultiBlock extends SidedBlock {
  private def controller(world: World, x: Int, y: Int, z: Int): Option[MTEMultiBlockBase] =
    world.getTileEntity(x, y, z) match {
      case tile: IGregTechTileEntity => Option(tile.getMetaTileEntity).collect {
        case machine: MTEMultiBlockBase => machine
      }
      case _ => None
    }

  override def worksWith(world: World, x: Int, y: Int, z: Int, side: ForgeDirection): Boolean =
    controller(world, x, y, z).isDefined

  override def createEnvironment(world: World, x: Int, y: Int, z: Int, side: ForgeDirection): ManagedEnvironment =
    controller(world, x, y, z).map(new Environment(_)).orNull

  final class Environment(tile: MTEMultiBlockBase) extends ManagedTileEntityEnvironment[MTEMultiBlockBase](tile, "gt_multiblock") {
    @Callback(doc = "function():number -- Returns the number of maintenance problems.")
    def getMaintenanceProblems(context: Context, args: Arguments): Array[AnyRef] = result(tileEntity.getIdealStatus - tileEntity.getRepairStatus)
  }
}

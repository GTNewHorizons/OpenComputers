package li.cil.oc.integration.gregtech;

import bartworks.util.MathUtils
import gregtech.api.interfaces.metatileentity.IMetaTileEntity
import gregtech.api.interfaces.tileentity.IGregTechTileEntity
import li.cil.oc.api.driver.{NamedBlock, SidedBlock}
import li.cil.oc.api.machine.Arguments
import li.cil.oc.api.machine.Callback
import li.cil.oc.util.ResultWrapper.result
import li.cil.oc.api.machine.Context
import li.cil.oc.api.network.ManagedEnvironment
import li.cil.oc.api.prefab.DriverSidedTileEntity
import li.cil.oc.integration.ManagedTileEntityEnvironment
import net.minecraft.tileentity.TileEntity
import net.minecraft.world.World
import net.minecraftforge.common.util.ForgeDirection
import gregtech.common.tileentities.machines.multi.MTEPlasmaForge

object DriverDTPF extends SidedBlock {

  override def worksWith(world: World, x: Int, y: Int, z: Int, side: ForgeDirection): Boolean = {
    world.getTileEntity(x, y, z) match {
      case tile: IGregTechTileEntity => tile.getMetaTileEntity.isInstanceOf[MTEPlasmaForge]
      case _ => false
    }
  }

  override def createEnvironment(world: World, x: Int, y: Int, z: Int, side: ForgeDirection): ManagedEnvironment = {
    val tile = world.getTileEntity(x, y, z).asInstanceOf[IGregTechTileEntity]
    new Environment(tile.getMetaTileEntity.asInstanceOf[MTEPlasmaForge])
  }

  final class Environment(tile: MTEPlasmaForge) extends ManagedTileEntityEnvironment[MTEPlasmaForge](tile, "DTPF") with NamedBlock {
    override def preferredName(): String = "DTPF"

    override def priority(): Int = 0

    @Callback(direct = true, doc = "function():boolean -- Returns whether this block has convergence enabled.")
    def isConvergenceEnabled(context: Context, args: Arguments): Array[AnyRef] = result(tileEntity.getConvergenceStatus)

    @Callback(doc = "function(enabled:boolean):boolean -- Sets whether this block has convergence enabled.")
    def setConvergenceEnabled(context: Context, args: Arguments): Array[AnyRef] = {
      tileEntity.setConvergenceStatus(args.checkBoolean(0));
      result(true)
    }

    @Callback(direct = true, doc = "function():number -- Returns the catalyst tier this block uses when convergence is enabled.")
    def getConvergenceCatalystType(context: Context, args: Arguments): Array[AnyRef] = result(tileEntity.getCatalystTypeForRecipesWithoutCatalyst)

    @Callback(doc = "function(tier:number):boolean, string -- Sets the catalyst tier for convergence. Returns true on success or nil, error if the passed tier is out of range.")
    def setConvergenceCatalystType(context: Context, args: Arguments): Array[AnyRef] = {
      val newValue = args.checkInteger(0);
      if (newValue < 1 || newValue > 5) {
        return result(false, "Invalid tier. Expected a value between 1 and 5.");
      }
      tileEntity.setCatalystTypeForRecipesWithoutCatalyst(newValue);
      result(true)
    }
  }
}

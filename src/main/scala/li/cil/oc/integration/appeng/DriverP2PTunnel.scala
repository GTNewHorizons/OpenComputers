package li.cil.oc.integration.appeng

import appeng.api.parts.IPartHost
import appeng.me.GridAccessException
import appeng.items.parts.ItemMultiPart
import appeng.parts.p2p.PartP2PTunnel
import com.glodblock.github.loader.ItemAndBlockHolder
import li.cil.oc.api.driver
import li.cil.oc.api.driver.{EnvironmentProvider, NamedBlock}
import li.cil.oc.api.machine.{Arguments, Callback, Context}
import li.cil.oc.integration.{ManagedTileEntityEnvironment, Mods}
import li.cil.oc.integration.appeng.internal.PartEnvironmentBase
import li.cil.oc.util.ExtendedArguments._
import li.cil.oc.util.ResultWrapper.result
import net.minecraft.item.ItemStack
import net.minecraft.world.World
import net.minecraftforge.common.util.ForgeDirection

import scala.reflect.ClassTag

object DriverP2PTunnel extends driver.SidedBlock {
  private def hasTunnel(host: IPartHost): Boolean =
    ForgeDirection.VALID_DIRECTIONS.exists(d => host.getPart(d).isInstanceOf[PartP2PTunnel[_]])

  override def worksWith(world: World, x: Int, y: Int, z: Int, side: ForgeDirection) =
    world.getTileEntity(x, y, z) match {
      case host: IPartHost => hasTunnel(host)
      case _ => false
    }

  override def createEnvironment(world: World, x: Int, y: Int, z: Int, side: ForgeDirection) =
    new Environment(world.getTileEntity(x, y, z).asInstanceOf[IPartHost])

  private def isP2PStack(stack: ItemStack): Boolean =
    stack != null && (isFluidP2PInterface(stack) ||
      stack.getItem == ItemMultiPart.instance &&
        ItemMultiPart.instance.getTypeByStack(stack).name().startsWith("P2PTunnel"))

  private def isFluidP2PInterface(stack: ItemStack): Boolean =
    Mods.Ae2Fc.isAvailable && stack.getItem == ItemAndBlockHolder.FLUID_INTERFACE_P2P

  // AE2 PartP2PTunnel.setOutput is private
  private lazy val setOutputMethod = {
    val m = classOf[PartP2PTunnel[_]].getDeclaredMethod("setOutput", java.lang.Boolean.TYPE)
    m.setAccessible(true)
    m
  }

  final class Environment(val host: IPartHost)(implicit val tag: ClassTag[PartP2PTunnel[_]])
    extends ManagedTileEntityEnvironment[IPartHost](host, "p2p")
    with NamedBlock
    with PartEnvironmentBase[PartP2PTunnel[_]] {
    override def preferredName = "p2p"
    override def priority = -1

    @Callback(doc = "function(side:number):string -- Returns the type of the P2P tunnel on the given side (PartP2PTunnelME, PartP2PItems, PartP2PLiquids, ...).")
    def getTunnelType(context: Context, args: Arguments): Array[AnyRef] = {
      result(getPart(args.checkSideAny(0)).getClass.getSimpleName)
    }

    @Callback(doc = "function(side:number):boolean -- Returns whether the P2P tunnel on the given side is an output")
    def isP2POutput(context: Context, args: Arguments): Array[AnyRef] =
      result(getPart(args.checkSideAny(0)).isOutput)

    @Callback(doc = "function(side:number, output:boolean):boolean -- Sets the P2P tunnel on the given side as output (true) or input (false) and rebinds it")
    def setOutput(context: Context, args: Arguments): Array[AnyRef] = {
      val tunnel = getPart(args.checkSideAny(0))
      val output = args.checkBoolean(1)
      try {
        val cache = tunnel.getProxy.getP2P
        val freq = tunnel.getFrequency
        val t = tunnel.asInstanceOf[PartP2PTunnel[_ <: PartP2PTunnel[_ <: AnyRef]]]
        cache.unbind(t)
        setOutputMethod.invoke(tunnel, java.lang.Boolean.valueOf(output))
        if (freq != 0) cache.updateFreq(t, freq)
        result(true)
      } catch {
        case _: GridAccessException => result(false)
      }
    }

    @Callback(doc = "function(side:number):string -- Returns the custom name of the P2P tunnel on the given side, or nil if it has none.")
    def getP2PName(context: Context, args: Arguments): Array[AnyRef] = {
      val tunnel = getPart(args.checkSideAny(0))
      result(if (tunnel.hasCustomName) tunnel.getCustomName else null)
    }

    @Callback(doc = "function(side:number, name:string):boolean -- Sets the custom name of the P2P tunnel on the given side (empty string to clear).")
    def setP2PName(context: Context, args: Arguments): Array[AnyRef] = {
      val tunnel = getPart(args.checkSideAny(0))
      tunnel.setCustomName(args.checkString(1))
      result(true)
    }

    @Callback(doc = "function(side:number):number -- Returns the frequency of the P2P tunnel on the given side (0 if unlinked).")
    def getFrequency(context: Context, args: Arguments): Array[AnyRef] =
      result(getPart(args.checkSideAny(0)).getFrequency)

    @Callback(doc = "function(side:number, frequency:number):boolean -- Sets the frequency of the P2P tunnel on the given side (0 to unlink).")
    def setFrequency(context: Context, args: Arguments): Array[AnyRef] = {
      val tunnel = getPart(args.checkSideAny(0))
      val freq = args.checkLong(1)
      try {
        val t = tunnel.asInstanceOf[PartP2PTunnel[_ <: PartP2PTunnel[_ <: AnyRef]]]
        val cache = tunnel.getProxy.getP2P
        // Frequency 0 unlinks
        if (freq == 0) cache.unbind(t) else cache.updateFreq(t, freq)
        result(true)
      } catch {
        case _: GridAccessException => result(false)
      }
    }
  }

  object Provider extends EnvironmentProvider {
    override def getEnvironment(stack: ItemStack): Class[_] =
      if (isP2PStack(stack)) classOf[Environment]
      else null
  }
}

package li.cil.oc.integration.appeng

import appeng.api.parts.IPartHost
import appeng.me.GridAccessException
import appeng.items.parts.ItemMultiPart
import appeng.parts.p2p.{PartP2PGT5Power, PartP2PInterface, PartP2PItems, PartP2PLight, PartP2PLiquids, PartP2POpenComputers, PartP2PRFPower, PartP2PRedstone, PartP2PSound, PartP2PTunnel, PartP2PTunnelME}
import li.cil.oc.api.driver
import li.cil.oc.api.driver.{EnvironmentProvider, NamedBlock}
import li.cil.oc.api.machine.{Arguments, Callback, Context}
import li.cil.oc.integration.ManagedTileEntityEnvironment
import li.cil.oc.util.ExtendedArguments._
import li.cil.oc.util.ResultWrapper.result
import net.minecraft.item.ItemStack
import net.minecraft.world.World
import net.minecraftforge.common.util.ForgeDirection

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
    stack != null && stack.getItem == ItemMultiPart.instance &&
      ItemMultiPart.instance.getTypeByStack(stack).name().startsWith("P2PTunnel")

  // AE2 PartP2PTunnel.setOutput is private
  private lazy val setOutputMethod = {
    val m = classOf[PartP2PTunnel[_]].getDeclaredMethod("setOutput", java.lang.Boolean.TYPE)
    m.setAccessible(true)
    m
  }

  final class Environment(val host: IPartHost)
    extends ManagedTileEntityEnvironment[IPartHost](host, "p2p")
    with NamedBlock {
    override def preferredName = "p2p"
    override def priority = 0

    private def tunnelAt(side: ForgeDirection): PartP2PTunnel[_] = host.getPart(side) match {
      case t: PartP2PTunnel[_] => t
      case _ => throw new IllegalArgumentException("no P2P tunnel on that side")
    }

    @Callback(doc = "function(side:number):string -- Returns the type of the P2P tunnel on the given side (me, item, fluid, redstone, ...).")
    def getTunnelType(context: Context, args: Arguments): Array[AnyRef] = {
      val t: AnyRef = tunnelAt(args.checkSideAny(0))
      result(t match {
        case _: PartP2PTunnelME => "me"
        case _: PartP2PRedstone => "redstone"
        case _: PartP2PItems => "item"
        case _: PartP2PLiquids => "fluid"
        case _: PartP2PRFPower => "rf"
        case _: PartP2PLight => "light"
        case _: PartP2POpenComputers => "opencomputers"
        case _: PartP2PGT5Power => "gt_eu"
        case _: PartP2PInterface => "me_interface"
        case _: PartP2PSound => "sound"
        case other => other.getClass.getSimpleName.stripPrefix("PartP2P").toLowerCase
      })
    }

    @Callback(doc = "function(side:number):boolean -- Returns whether the P2P tunnel on the given side is an output")
    def isOutput(context: Context, args: Arguments): Array[AnyRef] =
      result(tunnelAt(args.checkSideAny(0)).isOutput)

    @Callback(doc = "function(side:number, output:boolean):boolean -- Sets the P2P tunnel on the given side as output (true) or input (false) and rebinds it")
    def setOutput(context: Context, args: Arguments): Array[AnyRef] = {
      val tunnel = tunnelAt(args.checkSideAny(0))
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

    @Callback(doc = "function(side:number):number -- Returns the frequency of the P2P tunnel on the given side (0 if unlinked).")
    def getFrequency(context: Context, args: Arguments): Array[AnyRef] =
      result(tunnelAt(args.checkSideAny(0)).getFrequency)

    @Callback(doc = "function(side:number, frequency:number):boolean -- Sets the frequency of the P2P tunnel on the given side (0 to unlink).")
    def setFrequency(context: Context, args: Arguments): Array[AnyRef] = {
      val tunnel = tunnelAt(args.checkSideAny(0))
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

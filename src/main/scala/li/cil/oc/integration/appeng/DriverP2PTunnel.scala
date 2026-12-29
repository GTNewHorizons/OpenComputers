package li.cil.oc.integration.appeng

import appeng.api.AEApi
import appeng.api.config.SecurityPermissions
import appeng.api.parts.{IPartHost, IPartItem, PartItemStack}
import appeng.me.GridAccessException
import appeng.parts.p2p.{PartP2PTunnel, PartP2PTunnelNormal}
import appeng.util.Platform
import li.cil.oc.Settings
import li.cil.oc.api.driver
import li.cil.oc.api.driver.{EnvironmentProvider, NamedBlock}
import li.cil.oc.api.machine.{Arguments, Callback, Context}
import li.cil.oc.integration.ManagedTileEntityEnvironment
import li.cil.oc.integration.appeng.internal.PartEnvironmentBase
import li.cil.oc.util.ExtendedArguments._
import li.cil.oc.util.ResultWrapper.result
import net.minecraft.entity.player.EntityPlayer
import net.minecraft.item.ItemStack
import net.minecraft.world.{World, WorldServer}
import net.minecraftforge.common.util.FakePlayerFactory
import net.minecraftforge.common.util.ForgeDirection

import java.util.Locale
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
    stack != null && (stack.getItem match {
      case item: IPartItem => item.createPartFromItemStack(stack).isInstanceOf[PartP2PTunnel[_]]
      case _ => false
    })

  private lazy val tunnelTypes = {
    val parts = AEApi.instance.definitions.parts
    Map(
      "tunnelme" -> parts.p2PTunnelME,
      "redstone" -> parts.p2PTunnelRedstone,
      "items" -> parts.p2PTunnelItems,
      "liquids" -> parts.p2PTunnelLiquids,
      "ic2power" -> parts.p2PTunnelEU,
      "rfpower" -> parts.p2PTunnelRF,
      "light" -> parts.p2PTunnelLight,
      "sound" -> parts.p2PTunnelSound,
      "opencomputers" -> parts.p2PTunnelOpenComputers,
      "pressure" -> parts.p2PTunnelPneumaticCraft,
      "gt5power" -> parts.p2PTunnelGregtech)
  }

  private def raw(tunnel: PartP2PTunnel[_]) =
    tunnel.asInstanceOf[PartP2PTunnel[_ <: PartP2PTunnel[_ <: AnyRef]]]

  private def withPlayer(tunnel: PartP2PTunnel[_])(action: EntityPlayer => Array[AnyRef]): Array[AnyRef] =
    try {
      val world = tunnel.getTile.getWorldObj.asInstanceOf[WorldServer]
      val player = FakePlayerFactory.get(world, Settings.get.fakePlayerProfile)
      val security = tunnel.getProxy.getSecurity
      if (security.isAvailable && !security.hasPermission(player, SecurityPermissions.BUILD))
        result(Unit, "ae2 network permission denied")
      else action(player)
    } catch {
      case _: GridAccessException => result(Unit, "ae2 network grid access denied")
    }

  final class Environment(val host: IPartHost)(implicit val tag: ClassTag[PartP2PTunnel[_]])
    extends ManagedTileEntityEnvironment[IPartHost](host, "p2p")
    with NamedBlock
    with PartEnvironmentBase[PartP2PTunnel[_]] {
    override def preferredName = "p2p"
    override def priority = -1

    @Callback(doc = "function(side:number):string -- Returns the type of the P2P tunnel on the given side (tunnelme, items, liquids, ...).")
    def getP2PType(context: Context, args: Arguments): Array[AnyRef] = {
      result(getPart(args.checkSideAny(0)).getClass.getSimpleName.stripPrefix("PartP2P").toLowerCase(Locale.ROOT))
    }

    @Callback(doc = "function(side:number):boolean -- Returns whether the P2P tunnel on the given side is an output")
    def isP2POutput(context: Context, args: Arguments): Array[AnyRef] =
      result(getPart(args.checkSideAny(0)).isOutput)

    @Callback(doc = "function(side:number[, frequency:number]):number -- Makes the P2P tunnel on the given side an input and returns its frequency (a new one if omitted). (To change an input frequency use unbindP2P first).")
    def setP2PInput(context: Context, args: Arguments): Array[AnyRef] = {
      val tunnel = getPart(args.checkSideAny(0))
      val freq = args.optLong(1, 0L)
      withPlayer(tunnel) { player =>
        if (!tunnel.isOutput && tunnel.getFrequency != 0) {
          if (freq == 0 || freq == tunnel.getFrequency) result(tunnel.getFrequency)
          else result(Unit, "cannot change the frequency of an input, unbind it first")
        }
        else if (freq != 0 && tunnel.getProxy.getP2P.getInput(freq) != null)
          result(Unit, "p2p frequency already has an input")
        else {
          val input = tunnel.convertToInput(player, null)
          if (freq != 0) input.getProxy.getP2P.updateFreq(raw(input), freq)
          result(input.getFrequency)
        }
      }
    }

    @Callback(doc = "function(side:number, frequency:number):boolean -- Makes the P2P tunnel on the given side an output of the given frequency.")
    def setP2POutput(context: Context, args: Arguments): Array[AnyRef] = {
      val tunnel = getPart(args.checkSideAny(0))
      val freq = args.checkLong(1)
      if (freq == 0) throw new IllegalArgumentException("frequency cannot be 0, use unbindP2P")
      withPlayer(tunnel) { player =>
        result(tunnel.convertToOutput(player, tunnel.getItemStack(PartItemStack.Wrench), freq) != null)
      }
    }

    @Callback(doc = "function(side:number, type:string):boolean -- Changes the type of the P2P tunnel on the given side (same as getP2PType), keeping the frequency.")
    def setP2PType(context: Context, args: Arguments): Array[AnyRef] = {
      val tunnel = getPart(args.checkSideAny(0))
      val definition = tunnelTypes.getOrElse(args.checkString(1).toLowerCase(Locale.ROOT),
        throw new IllegalArgumentException("unknown tunnel type"))
      val stack = definition.maybeStack(1).orNull
      if (!tunnel.isInstanceOf[PartP2PTunnelNormal[_]]) result(Unit, "the type of this tunnel cannot be changed")
      else if (stack == null) result(Unit, "tunnel type is disabled")
      else if (stack.isItemEqual(tunnel.getItemStack(PartItemStack.Wrench))) result(true)
      else withPlayer(tunnel) { player =>
        if (tunnel.hasCustomName) stack.setStackDisplayName(tunnel.getCustomName)
        val freq = tunnel.getFrequency
        if (tunnel.isOutput && freq != 0) result(tunnel.convertToOutput(player, stack, freq) != null)
        else {
          val partHost = tunnel.getHost
          val side = tunnel.getSide
          val tile = tunnel.getTile
          partHost.removePart(side, false)
          partHost.getPart(partHost.addPart(stack, side, player)) match {
            case input: PartP2PTunnel[_] =>
              if (freq != 0) input.getProxy.getP2P.updateFreq(raw(input), freq)
              Platform.notifyBlocksOfNeighbors(tile.getWorldObj, tile.xCoord, tile.yCoord, tile.zCoord)
              result(true)
            case _ => result(Unit, "failed to place the new tunnel")
          }
        }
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
    def getP2PFrequency(context: Context, args: Arguments): Array[AnyRef] =
      result(getPart(args.checkSideAny(0)).getFrequency)

    @Callback(doc = "function(side:number):boolean -- Unlinks the P2P tunnel on the given side.")
    def unbindP2P(context: Context, args: Arguments): Array[AnyRef] = {
      val tunnel = getPart(args.checkSideAny(0))
      withPlayer(tunnel) { player =>
        tunnel.unbind(player)
        result(true)
      }
    }
  }

  object Provider extends EnvironmentProvider {
    override def getEnvironment(stack: ItemStack): Class[_] =
      if (isP2PStack(stack)) classOf[Environment]
      else null
  }
}

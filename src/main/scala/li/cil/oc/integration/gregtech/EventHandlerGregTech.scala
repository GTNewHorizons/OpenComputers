package li.cil.oc.integration.gregtech

import cpw.mods.fml.common.eventhandler.SubscribeEvent
import gregtech.api.interfaces.IDamagableItem
import gregtech.api.interfaces.tileentity.{IGregTechTileEntity, ITurnable}
import gregtech.api.items.MetaGeneratedTool
import li.cil.oc.api.event.{GeolyzerEvent, RobotUsedToolEvent}
import net.minecraft.item.ItemStack
import net.minecraft.util.{EnumChatFormatting, IChatComponent}

import scala.collection.convert.WrapAsScala._

object EventHandlerGregTech {
  @SubscribeEvent
  def onGeolyzerAnalyze(e: GeolyzerEvent.Analyze) {
    val world = e.host.world
    val te = world.getTileEntity(e.x, e.y, e.z)
    te match {
      case turnable: ITurnable =>
        e.data += "facing" -> turnable.getFrontFacing.name
      case _ =>
    }

    te match {
      case gtTe: IGregTechTileEntity =>
        val meta = gtTe.getMetaTileEntity
        if (meta != null) {
          val lines = new java.util.ArrayList[IChatComponent]()
          meta.getInfoData(lines)
          // Lua gets plain text, translated and formatted on the server.
          e.data += "sensorInformation" -> lines.map(line => EnumChatFormatting.getTextWithoutFormattingCodes(line.getUnformattedText)).toArray
          e.data += "machineType"       -> meta.getInventoryName
          e.data += "metaId"            -> meta.getClass.getSimpleName
          e.data += "gtMetaId"          -> Int.box(gtTe.getMetaTileID.toInt)
        }
      case _ =>
    }
  }

  @SubscribeEvent
  def onRobotApplyDamageRate(e: RobotUsedToolEvent.ApplyDamageRate) {
    (e.toolBeforeUse.getItem, e.toolAfterUse.getItem) match {
      case (itemBefore: IDamagableItem, itemAfter: IDamagableItem) =>
        val damage = MetaGeneratedTool.getToolDamage(e.toolAfterUse) - MetaGeneratedTool.getToolDamage(e.toolBeforeUse)
        if (damage > 0) {
          val actualDamage = damage * e.getDamageRate
          val repairedDamage =
            if (e.agent.player.getRNG.nextDouble() > 0.5)
              damage - math.floor(actualDamage).toInt
            else
              damage - math.ceil(actualDamage).toInt
          MetaGeneratedTool.setToolDamage(e.toolAfterUse, MetaGeneratedTool.getToolDamage(e.toolAfterUse) - repairedDamage)
        }
      case _ =>
    }
  }

  def getDurability(stack: ItemStack): Double = {
    stack.getItem match {
      case item: IDamagableItem => 1.0 - MetaGeneratedTool.getToolDamage(stack).toDouble / MetaGeneratedTool.getToolMaxDamage(stack).toDouble
      case _ => Double.NaN
    }
  }
}

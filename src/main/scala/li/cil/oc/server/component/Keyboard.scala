package li.cil.oc.server.component

import java.util

import li.cil.oc.Constants
import li.cil.oc.api.driver.DeviceInfo.DeviceAttribute
import li.cil.oc.api.driver.DeviceInfo.DeviceClass
import li.cil.oc.Settings
import li.cil.oc.api
import li.cil.oc.api.Network
import li.cil.oc.api.driver.DeviceInfo
import li.cil.oc.api.internal.Keyboard.UsabilityChecker
import li.cil.oc.api.machine.Arguments
import li.cil.oc.api.machine.Callback
import li.cil.oc.api.machine.Context
import li.cil.oc.api.network.EnvironmentHost
import li.cil.oc.api.network.Message
import li.cil.oc.api.network.Visibility
import li.cil.oc.api.prefab
import li.cil.oc.server.PacketSender
import li.cil.oc.util.ResultWrapper.result
import net.minecraft.entity.player.EntityPlayer
import net.minecraft.server.MinecraftServer

import scala.collection.convert.WrapAsJava._
import scala.collection.mutable

// TODO key up when screen is disconnected from which the key down came
// TODO key up after load for anything that was pressed

class Keyboard(val host: EnvironmentHost) extends prefab.ManagedEnvironment with api.internal.Keyboard with DeviceInfo {
  override val node = Network.newNode(this, Visibility.Network).
    withComponent("keyboard").
    create()

  val pressedKeys = mutable.Map.empty[EntityPlayer, mutable.Map[Integer, Character]]

  // Who last pressed Ctrl+C or Ctrl+X and when, until something was copied.
  private var copying: Option[(String, Long)] = None

  var usableOverride: Option[api.internal.Keyboard.UsabilityChecker] = None

  override def setUsableOverride(callback: UsabilityChecker) = usableOverride = Option(callback)

  // ----------------------------------------------------------------------- //

  private final lazy val deviceInfo = Map(
    DeviceAttribute.Class -> DeviceClass.Input,
    DeviceAttribute.Description -> "Keyboard",
    DeviceAttribute.Vendor -> Constants.DeviceInfo.DefaultVendor,
    DeviceAttribute.Product -> "Fancytyper MX-Stone"
  )

  override def getDeviceInfo: util.Map[String, String] = deviceInfo

  // ----------------------------------------------------------------------- //

  // Programs must not be able to replace what's in there unless the player asked for it.
  @Callback(doc = """function(text:string):boolean -- Puts text into the clipboard of the player that just pressed Ctrl+C or Ctrl+X. Works once per key press.""")
  def setClipboard(context: Context, args: Arguments): Array[AnyRef] = {
    val text = args.checkString(0)
    if (text.length > Settings.get.maxClipboardLength) return result(false, "text is too long")
    val player = copying.collect { case (name, time) if System.currentTimeMillis() - time < 5000 => name }.
      flatMap(name => Option(MinecraftServer.getServer.getConfigurationManager.func_152612_a(name)))
    copying = None
    player match {
      case Some(p) =>
        PacketSender.sendClipboard(p, text)
        result(true)
      case _ => result(false, "no player is copying")
    }
  }

  // ----------------------------------------------------------------------- //

  def releasePressedKeys(player: EntityPlayer) {
    pressedKeys.get(player) match {
      case Some(keys) => for ((code, char) <- keys) {
        if (Settings.get.inputUsername) {
          signal(player, "key_up", char, code, player.getCommandSenderName)
        }
        else {
          signal(player, "key_up", char, code)
        }
      }
      case _ =>
    }
    pressedKeys.remove(player)
  }

  // ----------------------------------------------------------------------- //

  override def onMessage(message: Message) = {
    message.data match {
      case Array(p: EntityPlayer, char: Character, code: Integer) if message.name == "keyboard.keyDown" =>
        if (isUseableByPlayer(p)) {
          pressedKeys.getOrElseUpdate(p, mutable.Map.empty[Integer, Character]) += code -> char
          if (char == 3 || char == 24) copying = Some((p.getCommandSenderName, System.currentTimeMillis()))
          if (Settings.get.inputUsername) {
            signal(p, "key_down", char, code, p.getCommandSenderName)
          }
          else {
            signal(p, "key_down", char, code)
          }
        }
      case Array(p: EntityPlayer, char: Character, code: Integer) if message.name == "keyboard.keyUp" =>
        pressedKeys.get(p) match {
          case Some(keys) if keys.contains(code) =>
            keys -= code
            if (Settings.get.inputUsername) {
              signal(p, "key_up", char, code, p.getCommandSenderName)
            }
            else {
              signal(p, "key_up", char, code)
            }
          case _ =>
        }
      case Array(p: EntityPlayer, value: String) if message.name == "keyboard.clipboard" =>
        if (isUseableByPlayer(p)) {
          val it = if (Settings.get.enableClipboardBatching) clipboardParts(value) else value.linesWithSeparators
          for (part <- it) {
            if (Settings.get.inputUsername) {
              signal(p, "clipboard", part, p.getCommandSenderName)
            }
            else {
              signal(p, "clipboard", part)
            }
          }
        }
      case _ =>
    }
  }

  // linesWithSeparators is used here deliberately: unlike lines it
  // retains the newline characters. The helper then fills parts by
  // character capacity, crossing line boundaries when possible and
  // splitting individual long lines when necessary.
  private def clipboardParts(value: String): Iterator[String] = {
    val limit = Settings.get.clipboardBatchSize max 1
    val parts = mutable.ArrayBuffer.empty[String]
    val current = new mutable.StringBuilder

    for (line <- value.linesWithSeparators) {
      var offset = 0
      while (offset < line.length) {
        val count = math.min(limit - current.length, line.length - offset)
        current.append(line.substring(offset, offset + count))
        offset += count

        if (current.length == limit) {
          parts += current.toString()
          current.clear()
        }
      }
    }

    if (current.nonEmpty) {
      parts += current.toString()
    }
    parts.iterator
  }

  // ----------------------------------------------------------------------- //

  def isUseableByPlayer(p: EntityPlayer) = usableOverride match {
    case Some(callback) => callback.isUsableByPlayer(this, p)
    case _ => p.getDistanceSq(host.xPosition, host.yPosition, host.zPosition) <= 64
  }

  protected def signal(args: AnyRef*) =
    node.sendToReachable("computer.checked_signal", args: _*)
}

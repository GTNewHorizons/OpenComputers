import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

import com.typesafe.config.ConfigFactory
import li.cil.oc.Settings
import li.cil.oc.api
import li.cil.oc.api.fs.Mode
import li.cil.oc.server.component.traits.WakeMessageAware
import li.cil.oc.server.fs.FileSystem
import li.cil.oc.server.machine.ArgumentsImpl
import li.cil.oc.server.network.Network
import li.cil.oc.util.ExtendedNBT
import li.cil.oc.util.ExtendedNBT._
import li.cil.oc.util.PackedColor
import li.cil.oc.util.TextBuffer
import net.minecraft.nbt.CompressedStreamTools
import net.minecraft.nbt.NBTTagCompound
import org.junit.runner.RunWith
import org.scalatest.FlatSpec
import org.scalatest.Matchers._
import org.scalatest.junit.JUnitRunner

import scala.io.Codec
import scala.io.Source

@RunWith(classOf[JUnitRunner])
class SavedTextTest extends FlatSpec {
  private val stream = classOf[Settings].getResourceAsStream("/application.conf")
  private val defaults = try Source.fromInputStream(stream)(Codec.UTF8).getLines().mkString("\n") finally stream.close()
  private val settingsField = Settings.getClass.getDeclaredFields.find(_.getType == classOf[Settings]).get
  settingsField.setAccessible(true)
  settingsField.set(Settings, new Settings(ConfigFactory.parseString(defaults).getConfig("opencomputers")))
  Network.isServer = () => true
  api.API.network = Network

  private val long = "x" * 70000
  private val longWide = "\u2500" * 30000

  private class Card extends api.prefab.ManagedEnvironment with WakeMessageAware

  private def saved(save: NBTTagCompound => Unit) = {
    val nbt = new NBTTagCompound()
    save(nbt)
    CompressedStreamTools.write(nbt, new DataOutputStream(new ByteArrayOutputStream()))
    nbt
  }

  "Saved text" should "be unchanged up to the limit" in {
    val longest = "\u2500" * ExtendedNBT.MaxStringLength
    limitString(longest) should be(longest)
    saved(_.setText("text", longest)).getString("text") should be(longest)
  }

  it should "be stored as bytes above the limit" in {
    for (text <- Seq(long, longWide)) {
      new String(saved(_.setText("text", text)).getByteArray("text"), "UTF-8") should be(text)
      saved(_.setString("text", limitString(text))).getString("text") should startWith(text.take(20000))
    }
  }

  "Item information" should "save with long text" in {
    for (text <- Seq(long, longWide)) {
      val nbt = mapToNbtRecursively(Map("label" -> "short", "lore" -> text, "oreNames" -> Array(text), "nested" -> Map("lore" -> text)))
      saved(_.setTag("item", nbt))
      nbt.getString("label") should be("short")
      new String(nbt.getByteArray("lore"), "UTF-8") should be(text)
      new String(nbt.getCompoundTag("nested").getByteArray("lore"), "UTF-8") should be(text)
      nbt.getTagList("oreNames", 8).getStringTagAt(0) should be(limitString(text))
    }
  }

  "A network packet" should "save with a long destination" in {
    saved(new Network.Packet("source", long, 1, Array("data"), 5).save).getString("data0") should be("data")
  }

  it should "keep its destination" in {
    for (destination <- Seq("target", "", null)) {
      val packet = new Network.Packet("source", destination, 1, Array("data"), 5)
      Network.newPacket(saved(packet.save)).destination should be(destination)
    }
  }

  "A text buffer" should "save very wide rows" in {
    val buffer = new TextBuffer(24000, 1, PackedColor.SingleBitFormat)
    buffer.fill(0, 0, 24000, 1, 0x2500)
    saved(buffer.save).getTagList("buffer", 8).getStringTagAt(0) should startWith("\u2500" * 160)
  }

  "A file system" should "not keep open files with a long path" in {
    val fs = FileSystem.fromMemory(1024 * 1024)
    fs.makeDirectory("folder") should be(true)
    fs.open("folder/file.txt", Mode.Write) should be > 0
    for (path <- Seq(long, longWide, "folder/" + long)) try fs.open(path, Mode.Write) catch { case _: java.io.IOException => }
    fs.makeDirectory("other")
    try fs.rename("other", long) catch { case _: java.io.IOException => }
    saved(fs.save).getTagList("output", 10).tagCount should be(1)
  }

  "A wake message" should "always be possible to save" in {
    val card = new Card
    card.setWakeMessage(null, new ArgumentsImpl(Seq("wake up")))
    for (text <- Seq(long, longWide)) try card.setWakeMessage(null, new ArgumentsImpl(Seq(text))) catch { case _: IllegalArgumentException => }
    saved(card.saveWakeMessage).getString("wakeMessage") should be("wake up")
  }
}

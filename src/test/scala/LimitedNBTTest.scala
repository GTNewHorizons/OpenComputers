import java.io.{ByteArrayInputStream, ByteArrayOutputStream, DataInputStream, DataOutputStream}

import li.cil.oc.util.LimitedNBT
import net.minecraft.nbt._
import org.junit.runner.RunWith
import org.scalatest.FlatSpec
import org.scalatest.Matchers._
import org.scalatest.junit.JUnitRunner

@RunWith(classOf[JUnitRunner])
class LimitedNBTTest extends FlatSpec {
  private val limit = 256 * 1024

  private def compound(content: DataOutputStream => Unit) = {
    val bytes = new ByteArrayOutputStream()
    val out = new DataOutputStream(bytes)
    out.writeByte(10)
    out.writeUTF("")
    content(out)
    out.writeByte(0)
    bytes.toByteArray
  }

  private def list(out: DataOutputStream, tagType: Int, size: Int): Unit = {
    out.writeByte(9)
    out.writeUTF("list")
    out.writeByte(tagType)
    out.writeInt(size)
    out.write(new Array[Byte](size))
  }

  private def array(out: DataOutputStream, length: Int): Unit = {
    out.writeByte(7)
    out.writeUTF("array")
    out.writeInt(length)
  }

  private def read(data: Array[Byte]) = LimitedNBT.read(new DataInputStream(new ByteArrayInputStream(data)), limit)

  "LimitedNBT" should "read a storage cell full of enchanted items" in {
    val cell = new NBTTagCompound()
    for (i <- 0 until 63) {
      val item = new NBTTagCompound()
      item.setShort("id", 5000)
      item.setByte("Count", 1)
      item.setShort("Damage", i.toShort)
      item.setLong("Cnt", Int.MaxValue)
      val enchantment = new NBTTagCompound()
      enchantment.setShort("id", 16)
      enchantment.setShort("lvl", 5)
      val enchantments = new NBTTagList()
      enchantments.appendTag(enchantment)
      val tag = new NBTTagCompound()
      tag.setTag("ench", enchantments)
      item.setTag("tag", tag)
      cell.setTag("#" + i, item)
      cell.setLong("@" + i, Int.MaxValue)
    }
    val bytes = new ByteArrayOutputStream()
    CompressedStreamTools.write(cell, new DataOutputStream(bytes))
    read(bytes.toByteArray) should be(cell)
    LimitedNBT.readCompressed(CompressedStreamTools.compress(cell), limit) should be(cell)
  }

  it should "read a large array" in {
    val size = limit - 1024
    read(compound(out => { array(out, size); out.write(new Array[Byte](size)) })).getByteArray("array").length should be(size)
  }

  it should "refuse many empty tags" in {
    a[RuntimeException] should be thrownBy read(compound(list(_, 10, 10000)))
  }

  it should "refuse arrays that claim to be larger than the limit" in {
    a[RuntimeException] should be thrownBy read(compound(array(_, 200000000)))
  }

  it should "refuse compressed data that is larger than the limit" in {
    val large = new NBTTagCompound()
    large.setByteArray("array", new Array[Byte](limit * 4))
    a[RuntimeException] should be thrownBy LimitedNBT.readCompressed(CompressedStreamTools.compress(large), limit)
  }
}

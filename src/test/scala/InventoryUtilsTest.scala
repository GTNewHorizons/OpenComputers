import li.cil.oc.util.InventoryUtils
import net.minecraft.inventory.IInventory
import net.minecraft.inventory.InventoryBasic
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraftforge.common.util.ForgeDirection
import org.junit.runner.RunWith
import org.scalatest.FlatSpec
import org.scalatest.Matchers._
import org.scalatest.junit.JUnitRunner

@RunWith(classOf[JUnitRunner])
class InventoryUtilsTest extends FlatSpec {
  private val item = new Item()
  private val otherItem = new Item()

  private class Basic extends InventoryBasic("test", false, 3)

  private class ReturnsCopies extends Basic {
    override def getStackInSlot(slot: Int): ItemStack = Option(super.getStackInSlot(slot)).map(_.copy()).orNull
  }

  private class WithoutDecrStackSize extends Basic {
    override def decrStackSize(slot: Int, amount: Int): ItemStack = null
  }

  private def sizes(inventory: IInventory) = (0 until inventory.getSizeInventory).map(slot => Option(inventory.getStackInSlot(slot)).fold(0)(_.stackSize))

  private def move(source: IInventory, sourceSlot: Int, sink: IInventory, sinkSlot: Option[Int], count: Int) =
    InventoryUtils.transferBetweenInventoriesSlots(source, ForgeDirection.UP, sourceSlot, sink, Option(ForgeDirection.DOWN), sinkSlot, count)

  for ((name, create) <- Seq[(String, () => IInventory)](
    "An inventory" -> (() => new Basic),
    "An inventory that returns copies" -> (() => new ReturnsCopies),
    "An inventory without decrStackSize" -> (() => new WithoutDecrStackSize))) {

    def filled(size: Int) = {
      val inventory = create()
      inventory.setInventorySlotContents(0, new ItemStack(item, size))
      inventory
    }

    name should "run out of items" in {
      val source = filled(2)
      val sink = new Basic
      (1 to 4).map(_ => move(source, 0, sink, None, 1)) should be(Seq(1, 1, 0, 0))
      sizes(source) should be(Seq(0, 0, 0))
      sizes(sink) should be(Seq(2, 0, 0))
    }

    it should "keep items that don't fit" in {
      val source = filled(40)
      val sink = new Basic
      sink.setInventorySlotContents(0, new ItemStack(item, 60))
      sink.setInventorySlotContents(1, new ItemStack(otherItem, 1))
      sink.setInventorySlotContents(2, new ItemStack(otherItem, 1))
      move(source, 0, sink, None, 64) should be(4)
      move(source, 0, sink, None, 64) should be(0)
      sizes(source) should be(Seq(36, 0, 0))
      sizes(sink) should be(Seq(64, 1, 1))
    }

    it should "merge added items" in {
      val sink = filled(10)
      val source = new Basic
      source.setInventorySlotContents(0, new ItemStack(item, 5))
      move(source, 0, sink, Some(0), 64) should be(5)
      sizes(source) should be(Seq(0, 0, 0))
      sizes(sink) should be(Seq(15, 0, 0))
    }

    it should "keep its items when moving them between its slots" in {
      val inventory = filled(40)
      for ((from, to) <- Seq(0 -> 1, 0 -> 1, 1 -> 0, 0 -> 0)) move(inventory, from, inventory, Some(to), 10)
      sizes(inventory) should be(Seq(30, 10, 0))
    }

    it should "not lose items to a simulated extraction" in {
      val inventory = filled(40)
      InventoryUtils.extractFromInventory(new ItemStack(item, 5), inventory, ForgeDirection.UP, simulate = true).stackSize should be(0)
      sizes(inventory) should be(Seq(40, 0, 0))
      InventoryUtils.extractFromInventory(new ItemStack(item, 5), inventory, ForgeDirection.UP).stackSize should be(0)
      sizes(inventory) should be(Seq(35, 0, 0))
    }
  }
}

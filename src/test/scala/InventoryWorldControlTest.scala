import com.typesafe.config.ConfigFactory
import li.cil.oc.Settings
import li.cil.oc.api.machine.Arguments
import li.cil.oc.api.machine.Context
import li.cil.oc.server.component.traits.InventoryWorldControl
import li.cil.oc.server.machine.ArgumentsImpl
import li.cil.oc.util.BlockPosition
import net.minecraft.entity.player.EntityPlayer
import net.minecraft.inventory.InventoryBasic
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraft.tileentity.TileEntityChest
import net.minecraft.world.World
import net.minecraftforge.common.util.ForgeDirection
import org.junit.runner.RunWith
import org.mockito.Matchers.anyInt
import org.mockito.Mockito.when
import org.scalatest.FlatSpec
import org.scalatest.Matchers._
import org.scalatest.junit.JUnitRunner
import org.scalatest.mock.MockitoSugar

import scala.io.Codec
import scala.io.Source

@RunWith(classOf[JUnitRunner])
class InventoryWorldControlTest extends FlatSpec with MockitoSugar {
  private val stream = classOf[Settings].getResourceAsStream("/application.conf")
  private val defaults = try Source.fromInputStream(stream)(Codec.UTF8).getLines().mkString("\n") finally stream.close()
  private val settingsField = Settings.getClass.getDeclaredFields.find(_.getType == classOf[Settings]).get
  settingsField.setAccessible(true)
  settingsField.set(Settings, new Settings(ConfigFactory.parseString(defaults).getConfig("opencomputers")))

  private class Robot(allowed: Boolean, useable: Boolean) extends InventoryWorldControl {
    val chest = new TileEntityChest {
      override def isUseableByPlayer(player: EntityPlayer) = useable

      override def markDirty() {}
    }
    chest.setInventorySlotContents(0, new ItemStack(new Item(), 10))
    private val chestWorld = mock[World]
    when(chestWorld.blockExists(anyInt, anyInt, anyInt)).thenReturn(true)
    when(chestWorld.getTileEntity(anyInt, anyInt, anyInt)).thenReturn(chest)

    override val inventory = new InventoryBasic("robot", false, 4)
    override var selectedSlot = 0
    override val position = BlockPosition(0, 64, 0, chestWorld)
    override val fakePlayer = mock[EntityPlayer]

    override def mayInteract(blockPos: BlockPosition, face: ForgeDirection) = allowed

    override protected def checkSideForAction(args: Arguments, n: Int) = ForgeDirection.NORTH

    def suck(count: Int): AnyRef = suck(mock[Context], new ArgumentsImpl(Seq(Int.box(2), Int.box(count))))(0)
  }

  "suck" should "take items from an inventory" in {
    val robot = new Robot(allowed = true, useable = true)
    robot.suck(4) should be(4)
    robot.chest.getStackInSlot(0).stackSize should be(6)
    robot.inventory.getStackInSlot(0).stackSize should be(4)
  }

  it should "leave inventories alone that it may not use" in {
    for ((allowed, useable) <- Seq((false, true), (true, false))) {
      val robot = new Robot(allowed, useable)
      robot.suck(4) should equal(false)
      robot.chest.getStackInSlot(0).stackSize should be(10)
      robot.inventory.getStackInSlot(0) should be(null)
    }
  }
}

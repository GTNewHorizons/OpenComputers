package li.cil.oc.integration.opencomputers

import java.io

import li.cil.oc.Constants
import li.cil.oc.OpenComputers
import li.cil.oc.Settings
import li.cil.oc.api
import li.cil.oc.api.network.EnvironmentHost
import li.cil.oc.common.SaveHandler
import li.cil.oc.common.Slot
import li.cil.oc.server.fs.FileSystem
import net.minecraft.item.ItemStack

// This is deprecated and kept for compatibility with old saves.
// As of OC 1.5.10, loot disks are generated using normal floppies, and using
// a factory system that allows third-party mods to register loot disks.
object DriverLootDisk extends Item {
  override def worksWith(stack: ItemStack) =
    isOneOf(stack, api.Items.get(Constants.ItemName.LootDisk))

  override def createEnvironment(stack: ItemStack, host: EnvironmentHost) =
    if (!host.world.isRemote && stack.hasTagCompound) {
      val lootName = stack.getTagCompound.getString(Settings.namespace + "lootPath")
      val lootPath = "loot/" + lootName
      val fs = FileSystem.resolveInside(new io.File(SaveHandler.savePath, "loot"), lootName) match {
        case Some(path) if path.isDirectory => api.FileSystem.fromSaveDirectory(lootPath, 0, false)
        case Some(_) => api.FileSystem.fromClass(OpenComputers.getClass, Settings.resourceDomain, lootPath)
        case _ =>
          OpenComputers.log.warn(s"Refused to open loot disk with invalid path '$lootName'.")
          null
      }
      val label =
        if (dataTag(stack).hasKey(Settings.namespace + "fs.label")) {
          dataTag(stack).getString(Settings.namespace + "fs.label")
        }
        else null
      api.FileSystem.asManagedEnvironment(fs, label, host, Settings.resourceDomain + ":floppy_access")
    }
    else null

  override def slot(stack: ItemStack) = Slot.Floppy
}
package li.cil.oc.util

import net.minecraft.entity.player.EntityPlayer
import net.minecraft.nbt.NBTTagCompound

object PlayerUtils {
  /** Removes path separators, as Minecraft and other mods use player names as file names. */
  def cleanName(name: String): String = name.filterNot(c => c == '/' || c == '\\')

  def persistedData(player: EntityPlayer): NBTTagCompound = {
    val nbt = player.getEntityData
    if (!nbt.hasKey(EntityPlayer.PERSISTED_NBT_TAG)) {
      nbt.setTag(EntityPlayer.PERSISTED_NBT_TAG, new NBTTagCompound())
    }
    nbt.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG)
  }

  def spawnParticleAround(player: EntityPlayer, effectName: String, chance: Double = 1.0): Unit = {
    val rng = player.getEntityWorld.rand
    if (chance >= 1 || rng.nextDouble() < chance) {
      val bounds = player.boundingBox
      val x = bounds.minX + (bounds.maxX - bounds.minX) * rng.nextDouble() * 1.5
      val y = bounds.minY + (bounds.maxY - bounds.minY) * rng.nextDouble() * 0.5
      val z = bounds.minZ + (bounds.maxZ - bounds.minZ) * rng.nextDouble() * 1.5
      player.getEntityWorld.spawnParticle(effectName, x, y, z, 0, 0, 0)
    }
  }
}

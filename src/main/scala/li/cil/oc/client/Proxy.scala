package li.cil.oc.client

import cpw.mods.fml.client.registry.ClientRegistry
import cpw.mods.fml.client.registry.RenderingRegistry
import cpw.mods.fml.common.FMLCommonHandler
import cpw.mods.fml.common.event.FMLInitializationEvent
import cpw.mods.fml.common.event.FMLPreInitializationEvent
import cpw.mods.fml.common.network.NetworkRegistry
import cpw.mods.fml.common.registry.LanguageRegistry
import cpw.mods.fml.relauncher.ReflectionHelper
import li.cil.oc.Constants
import li.cil.oc.OpenComputers
import li.cil.oc.Settings
import li.cil.oc.api
import li.cil.oc.client
import li.cil.oc.client.renderer.FrameStart
import li.cil.oc.client.renderer.HighlightRenderer
import li.cil.oc.client.renderer.MFUTargetRenderer
import li.cil.oc.client.renderer.PetRenderer
import li.cil.oc.client.renderer.TextBufferRenderCache
import li.cil.oc.client.renderer.WirelessNetworkDebugRenderer
import li.cil.oc.client.renderer.block.BlockRenderer
import li.cil.oc.client.renderer.entity.DroneRenderer
import li.cil.oc.client.renderer.glsl.GlslDialect
import li.cil.oc.client.renderer.item.ItemRenderer
import li.cil.oc.client.renderer.tileentity._
import li.cil.oc.common.component.TextBuffer
import li.cil.oc.common.entity.Drone
import li.cil.oc.common.event.NanomachinesHandler
import li.cil.oc.common.event.RackMountableRenderHandler
import li.cil.oc.common.init.Items
import li.cil.oc.common.tileentity
import li.cil.oc.common.{Proxy => CommonProxy}
import li.cil.oc.util.Audio
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.IReloadableResourceManager
import net.minecraft.client.resources.IResource
import net.minecraft.client.resources.IResourceManager
import net.minecraft.client.resources.IResourceManagerReloadListener
import net.minecraft.util.ResourceLocation
import net.minecraft.util.StringTranslate
import net.minecraftforge.client.MinecraftForgeClient
import net.minecraftforge.common.MinecraftForge
import org.lwjgl.opengl.GLContext

import java.io.IOException
import scala.collection.convert.WrapAsScala._

private[oc] class Proxy extends CommonProxy {
  private lazy val translator = ReflectionHelper.getPrivateValue[StringTranslate, StringTranslate](
    classOf[StringTranslate], null.asInstanceOf[StringTranslate], "instance", "field_74817_a")

  private lazy val translations = ReflectionHelper.findField(classOf[StringTranslate], "languageList", "field_74816_c")

  // Read by hand, as Angelica hooks Locale.loadLocaleDataFiles to remember the selected languages.
  private lazy val englishTranslations = {
    val resources = Minecraft.getMinecraft.getResourceManager
    val table = new java.util.HashMap[String, String]
    for (domain <- resources.getResourceDomains) {
      val location = new ResourceLocation(domain.asInstanceOf[String], "lang/en_US.lang")
      try {
        for (resource <- resources.getAllResources(location)) {
          val stream = resource.asInstanceOf[IResource].getInputStream
          try table.putAll(StringTranslate.parseLangFile(stream)) finally stream.close()
        }
      } catch {
        case _: IOException => // This domain has no English file.
      }
    }
    LanguageRegistry.instance.mergeLanguageTable(table, "en_US")
    table
  }

  override def inEnglish[T](f: => T): T = {
    if (Minecraft.getMinecraft.getLanguageManager.getCurrentLanguage.getLanguageCode == "en_US") return f
    val english = englishTranslations
    // Translating synchronizes on the translator, so other threads wait while the table is swapped.
    translator.synchronized {
      val selected = translations.get(translator)
      translations.set(translator, english)
      try f finally translations.set(translator, selected)
    }
  }

  override def preInit(e: FMLPreInitializationEvent) {
    super.preInit(e)

    api.API.manual = client.Manual

    CommandHandler.register()

    MinecraftForge.EVENT_BUS.register(gui.Icons)
  }

  override def init(e: FMLInitializationEvent) {
    super.init(e)

    OpenComputers.channel.register(client.PacketHandler)

    GlslDialect.init()

    Settings.blockRenderId = RenderingRegistry.getNextAvailableRenderId
    RenderingRegistry.registerBlockHandler(BlockRenderer)
    RenderingRegistry.registerEntityRenderingHandler(classOf[Drone], DroneRenderer)

    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Assembler], MeshBackend.active.overlayRenderer(Overlays.Assembler))
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Case], MeshBackend.active.overlayRenderer(Overlays.Case))
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Charger], MeshBackend.active.overlayRenderer(Overlays.Charger))
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Geolyzer], MeshBackend.active.overlayRenderer(Overlays.Geolyzer))
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Microcontroller], MeshBackend.active.overlayRenderer(Overlays.Microcontroller))
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Raid], MeshBackend.active.overlayRenderer(Overlays.Raid))
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.DiskDrive], DiskDriveRenderer)
    if (GLContext.getCapabilities.OpenGL15)
      ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Hologram], HologramRenderer)
    else
      ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Hologram], HologramRendererFallback)
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.PowerDistributor], MeshBackend.active.overlayRenderer(Overlays.PowerDistributor))
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Printer], PrinterRenderer)
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Rack], RackRenderer)
    val switch = MeshBackend.active.overlayRenderer(Overlays.Switch)
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Switch], switch)
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.AccessPoint], switch)
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Relay], switch)
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.RobotProxy], RobotRenderer)
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Screen], ScreenRenderer)
    ClientRegistry.bindTileEntitySpecialRenderer(classOf[tileentity.Transposer], MeshBackend.active.overlayRenderer(Overlays.Transposer))

    MinecraftForgeClient.registerItemRenderer(Items.get(Constants.ItemName.Floppy).createItemStack(1).getItem, ItemRenderer)
    MinecraftForgeClient.registerItemRenderer(Items.get(Constants.BlockName.Cable).createItemStack(1).getItem, ItemRenderer)
    MinecraftForgeClient.registerItemRenderer(Items.get(Constants.BlockName.Print).createItemStack(1).getItem, ItemRenderer)

    ClientRegistry.registerKeyBinding(KeyBindings.materialCosts)
    ClientRegistry.registerKeyBinding(KeyBindings.clipboardPaste)

    MinecraftForge.EVENT_BUS.register(HighlightRenderer)
    MinecraftForge.EVENT_BUS.register(NanomachinesHandler.Client)
    MinecraftForge.EVENT_BUS.register(PetRenderer)
    MinecraftForge.EVENT_BUS.register(RackMountableRenderHandler)
    MinecraftForge.EVENT_BUS.register(Sound)
    MinecraftForge.EVENT_BUS.register(TextBuffer)
    MinecraftForge.EVENT_BUS.register(MFUTargetRenderer)
    MinecraftForge.EVENT_BUS.register(WirelessNetworkDebugRenderer)

    NetworkRegistry.INSTANCE.registerGuiHandler(OpenComputers, GuiHandler)

    FMLCommonHandler.instance.bus.register(Audio)
    HologramMesh.active.init()
    FMLCommonHandler.instance.bus.register(TextBufferRenderCache)
    FMLCommonHandler.instance.bus.register(FrameStart)
    Minecraft.getMinecraft.getResourceManager.asInstanceOf[IReloadableResourceManager].registerReloadListener(new IResourceManagerReloadListener {
      override def onResourceManagerReload(manager: IResourceManager) {
        FrameStart.reloadPending = true
      }
    })
    FMLCommonHandler.instance.bus.register(PetRenderer)
    FMLCommonHandler.instance.bus.register(Sound)
  }
}

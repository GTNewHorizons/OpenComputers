package li.cil.oc.client.gui.traits

import li.cil.oc.{Localization, OpenComputers, Settings, api}
import li.cil.oc.client.{KeyBindings, LocalEcho, Numpad, Textures}
import li.cil.oc.common.EventHandler
import li.cil.oc.integration.util.NEI
import li.cil.oc.util.RenderState
import net.minecraft.client.Minecraft
import net.minecraft.client.audio.PositionedSoundRecord
import net.minecraft.client.gui.GuiScreen
import net.minecraft.client.gui.inventory.GuiContainer
import net.minecraft.client.renderer.Tessellator
import net.minecraft.util.ResourceLocation
import org.lwjgl.input.Keyboard
import org.lwjgl.opengl.GL11

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import scala.collection.JavaConverters.asScalaIteratorConverter
import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

trait InputBuffer extends DisplayBuffer {
  protected def buffer: api.internal.TextBuffer

  override protected def bufferColumns = if (buffer == null) 0 else buffer.getViewportWidth

  override protected def bufferRows = if (buffer == null) 0 else buffer.getViewportHeight

  protected def hasKeyboard: Boolean

  // What was sent to the computer for each key that is held down.
  private val pressedKeys = mutable.Map.empty[Int, (Char, Int)]

  private var showKeyboardMissing = 0L

  override def doesGuiPauseGame = false

  override def initGui() = {
    super.initGui()
    Keyboard.enableRepeatEvents(true)
  }

  override protected def drawBufferLayer() {
    super.drawBufferLayer()

    if (System.currentTimeMillis() - showKeyboardMissing < 1000) {
      Minecraft.getMinecraft.getTextureManager.bindTexture(Textures.guiKeyboardMissing)
      GL11.glDisable(GL11.GL_DEPTH_TEST)
      val t = Tessellator.instance
      t.startDrawingQuads()
      val x = bufferX + buffer.renderWidth - 16
      val y = bufferY + buffer.renderHeight - 16
      t.addVertexWithUV(x, y + 16, 0, 0, 1)
      t.addVertexWithUV(x + 16, y + 16, 0, 1, 1)
      t.addVertexWithUV(x + 16, y, 0, 1, 0)
      t.addVertexWithUV(x, y, 0, 0, 0)
      t.draw()
      GL11.glEnable(GL11.GL_DEPTH_TEST)

      RenderState.checkError(this, ".drawBufferLayer: keyboard icon")
    }
  }

  override def onGuiClosed() = {
    super.onGuiClosed()
    if (buffer != null) for ((char, code) <- pressedKeys.values) {
      buffer.keyUp(char, code, null)
    }
    Keyboard.enableRepeatEvents(false)
  }

  override def handleKeyboardInput() {
    super.handleKeyboardInput()

    if (this.isInstanceOf[GuiContainer] && NEI.isInputFocused) return

    val eventKey = Keyboard.getEventKey
    if (buffer != null && eventKey != Keyboard.KEY_ESCAPE && eventKey != Keyboard.KEY_F11) {
      if (hasKeyboard) {
        val (char, code) = Numpad.translate(Keyboard.getEventCharacter, eventKey)
        val isNewPress = Keyboard.getEventKeyState && !Keyboard.isRepeatEvent
        val isPasting = isNewPress && isShortcut('v', char)
        if (Keyboard.getEventKeyState) {
          val isShortcutHere = isPasting || isNewPress && isShortcut('c', char) && copySelection()
          // Repeats of keys that were not sent belong to shortcuts, so don't send those either.
          val shouldSend = if (pressedKeys.contains(eventKey)) !LocalEcho.isModifier(code) else isNewPress
          if (!isShortcutHere && shouldSend) {
            buffer.keyDown(char, code, null)
            pressedKeys += eventKey -> (char, code)
          }
        }
        else pressedKeys.remove(eventKey) match {
          case Some((pressedChar, pressedCode)) => buffer.keyUp(pressedChar, pressedCode, null)
          case _ => // Wasn't pressed while viewing the screen.
        }

        if (isPasting || KeyBindings.isPastingClipboard) {
          buffer.clipboard(GuiScreen.getClipboardString, null)
        }
      }
      else {
        showKeyboardMissing = System.currentTimeMillis()
      }
    }
  }

  override protected def mouseClicked(x: Int, y: Int, button: Int) {
    super.mouseClicked(x, y, button)
    val isMiddleMouseButton = button == 2
    val isBoundMouseButton = KeyBindings.isPastingClipboard
    if (buffer != null && (isMiddleMouseButton || isBoundMouseButton)) {
      if (hasKeyboard) {
        buffer.clipboard(GuiScreen.getClipboardString, null)
      }
      else {
        showKeyboardMissing = System.currentTimeMillis()
      }
    }
  }

  /** Copies the selected text, if there is any. */
  protected def copySelection(): Boolean = false

  private def isShortcut(letter: Char, char: Char) = {
    val isMac = Minecraft.isRunningOnMac
    val isControlHeld = if (isMac) isHeld(Keyboard.KEY_LMETA, Keyboard.KEY_RMETA) else isHeld(Keyboard.KEY_LCONTROL, Keyboard.KEY_RCONTROL)
    isControlHeld && !isHeld(Keyboard.KEY_LMENU, Keyboard.KEY_RMENU) && (char == letter - 'a' + 1 || isMac && char.toLower == letter)
  }

  /** Whether one of these keys was held during the current event. Keyboard knows whether it is now, which is too late after a slow frame. */
  private def isHeld(codes: Int*) = codes.exists(code => pressedKeys.contains(code) || Keyboard.isKeyDown(code))

  private case class FileResult(relativePath: String, file: File)

  private def getFiles(path: String): List[FileResult] = {
    val rootFile = new File(path)
    if (rootFile.isDirectory) {
      val basePath = rootFile.getAbsoluteFile.getParentFile.toPath
      val stream = Files.walk(rootFile.toPath)
      try {
        stream.iterator().asScala.filter(Files.isRegularFile(_)).map { path =>
          val relative = basePath.relativize(path.toAbsolutePath).toString
          FileResult(relative, path.toFile)
        }.toList
      } finally {
        stream.close()
      }
    } else {
      List(FileResult(rootFile.getName, rootFile))
    }
  }

  private def playErrorSound(): Unit = {
    val player = this.mc.thePlayer
    val handler = this.mc.getSoundHandler
    handler.playSound(new PositionedSoundRecord(new ResourceLocation("note.harp"), 1, 1, player.posX.toFloat, player.posY.toFloat, player.posZ.toFloat))
  }

  def handleDropFile(filePath: String): Unit = {
    Future {
      val allFiles = getFiles(filePath)
      if (allFiles.size > Settings.get.maxDropFileCount) {
        EventHandler.scheduleClient(() => {
          this.mc.thePlayer.addChatMessage(Localization.InputBuffer.TooManyFiles)
          playErrorSound()
        })
      }
      else if (allFiles.exists(_.file.length() > Settings.get.maxDropFileSize)) {
        EventHandler.scheduleClient(() => {
          this.mc.thePlayer.addChatMessage(Localization.InputBuffer.FileTooLarge)
          playErrorSound()
        })
      }
      else if (allFiles.exists(_.relativePath.length() > Settings.get.maxDropFileNameLength)) {
        EventHandler.scheduleClient(() => {
          this.mc.thePlayer.addChatMessage(Localization.InputBuffer.FileNameTooLong)
          playErrorSound()
        })
      }
      else {
        allFiles.foreach {
          case FileResult(path, file) =>
            val content = Files.readAllBytes(file.toPath)
            EventHandler.scheduleClient(() => {
              buffer.dropFile(path, content, null)
            })
        }
      }
    }.failed.foreach { e =>
      OpenComputers.log.warn("Failed to handle drop file.", e)
    }
  }
}

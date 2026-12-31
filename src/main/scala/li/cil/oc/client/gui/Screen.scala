package li.cil.oc.client.gui

import li.cil.oc.api
import li.cil.oc.client.LocalEcho
import li.cil.oc.client.renderer.TextBufferRenderCache
import li.cil.oc.client.renderer.gui.BufferRenderer
import li.cil.oc.util.FontUtils
import li.cil.oc.util.RenderState
import net.minecraft.client.gui.Gui
import net.minecraft.client.gui.GuiScreen
import org.lwjgl.input.Keyboard
import org.lwjgl.input.Mouse
import org.lwjgl.opengl.GL11

class Screen(val buffer: api.internal.TextBuffer, val hasMouse: Boolean, val hasKeyboardCallback: () => Boolean, val hasPower: () => Boolean) extends traits.InputBuffer {
  override protected def hasKeyboard = hasKeyboardCallback()

  override protected def bufferX = 8 + x

  override protected def bufferY = 8 + y

  private val bufferMargin = BufferRenderer.margin + BufferRenderer.innerMargin

  private var didClick = false

  private var x, y = 0

  private var innerWidth, innerHeight = 0

  private var mx, my = -1

  // First and last selected cell, in the order they were selected in.
  private var selection: Option[((Int, Int), (Int, Int))] = None

  private var selectionStart: Option[(Int, Int)] = None

  override def handleKeyboardInput() {
    super.handleKeyboardInput()
    if (Keyboard.getEventKeyState && !LocalEcho.isModifier(Keyboard.getEventKey)) selection = None
  }

  override def handleMouseInput() {
    super.handleMouseInput()
    if (hasMouse && Mouse.hasWheel && Mouse.getEventDWheel != 0) {
      val mouseX = Mouse.getEventX * width / mc.displayWidth
      val mouseY = height - Mouse.getEventY * height / mc.displayHeight - 1
      toBufferCoordinates(mouseX, mouseY) match {
        case Some((bx, by)) =>
          val scroll = math.signum(Mouse.getEventDWheel)
          buffer.mouseScroll(bx, by, scroll, null)
        case _ => // Ignore when out of bounds.
      }
    }
  }

  override protected def mouseClicked(mouseX: Int, mouseY: Int, button: Int) {
    super.mouseClicked(mouseX, mouseY, button)
    selection = None
    // Same as in other terminals, shift is for selecting text in programs that use the mouse.
    if (button == 0 && (!hasMouse || GuiScreen.isShiftKeyDown)) {
      selectionStart = toBufferCoordinates(mouseX, mouseY).map(cell)
    }
    else if (hasMouse) {
      if (button == 0 || button == 1) {
        clickOrDrag(mouseX, mouseY, button)
      }
    }
  }

  protected override def mouseClickMove(mouseX: Int, mouseY: Int, button: Int, timeSinceLast: Long) {
    super.mouseClickMove(mouseX, mouseY, button, timeSinceLast)
    if (selectionStart.isDefined) {
      for (start <- selectionStart; end <- toBufferCoordinates(mouseX, mouseY).map(cell)) {
        selection = if (selection.isDefined || start != end) Some((start, end)) else None
      }
    }
    else if (hasMouse && timeSinceLast > 10) {
      if (button == 0 || button == 1) {
        clickOrDrag(mouseX, mouseY, button)
      }
    }
  }

  protected override def mouseMovedOrUp(mouseX: Int, mouseY: Int, button: Int) {
    super.mouseMovedOrUp(mouseX, mouseY, button)
    if (button == 0) selectionStart = None
    if (hasMouse && button >= 0) {
      if (didClick) {
        toBufferCoordinates(mouseX, mouseY) match {
          case Some((bx, by)) => buffer.mouseUp(bx, by, button, null)
          case _ => buffer.mouseUp(-1.0, -1.0, button, null)
        }
      }
      didClick = false
      mx = -1
      my = -1
    }
  }

  private def clickOrDrag(mouseX: Int, mouseY: Int, button: Int) {
    toBufferCoordinates(mouseX, mouseY) match {
      case Some((bx, by)) if bx.toInt != mx || (by*2).toInt != my =>
        if (mx >= 0 && my >= 0) buffer.mouseDrag(bx, by, button, null)
        else buffer.mouseDown(bx, by, button, null)
        didClick = true
        mx = bx.toInt
        my = (by*2).toInt // for high precision mode, sends some unnecessary packets when not using it, but eh
      case _ =>
    }
  }

  private def cell(position: (Double, Double)) = (position._1.toInt, position._2.toInt)

  override protected def copySelection(): Boolean = {
    for ((start, end) <- selection) {
      GuiScreen.setClipboardString(Screen.selectedRows(start, end, buffer.getViewportWidth, buffer.getViewportHeight).
        map { case (row, from, to) => Screen.text(buffer.getCodePoint(_, row), from, to) }.mkString("\n"))
    }
    selection.isDefined
  }

  private def toBufferCoordinates(mouseX: Int, mouseY: Int): Option[(Double, Double)] = {
    val bx = (mouseX - x - bufferMargin) / scale / TextBufferRenderCache.renderer.charRenderWidth
    val by = (mouseY - y - bufferMargin) / scale / TextBufferRenderCache.renderer.charRenderHeight
    val bw = buffer.getViewportWidth
    val bh = buffer.getViewportHeight
    if (bx >= 0 && by >= 0 && bx < bw && by < bh) Some((bx, by))
    else None
  }

  override def drawScreen(mouseX: Int, mouseY: Int, dt: Float): Unit = {
    super.drawScreen(mouseX, mouseY, dt)
    drawBufferLayer()
  }

  override def drawBuffer() {
    GL11.glTranslatef(x, y, 0)
    BufferRenderer.drawBackground(innerWidth, innerHeight)
    if (hasPower()) {
      GL11.glTranslatef(bufferMargin, bufferMargin, 0)
      GL11.glScaled(scale, scale, 1)
      RenderState.makeItBlend()
      BufferRenderer.drawText(buffer)
      for ((start, end) <- selection) {
        val w = TextBufferRenderCache.renderer.charRenderWidth
        val h = TextBufferRenderCache.renderer.charRenderHeight
        for ((row, from, to) <- Screen.selectedRows(start, end, buffer.getViewportWidth, buffer.getViewportHeight)) {
          Gui.drawRect(from * w, row * h, to * w, (row + 1) * h, Screen.SelectionColor)
        }
        GL11.glColor4f(1, 1, 1, 1)
      }
    }
  }

  override protected def changeSize(w: Double, h: Double) = {
    val bw = buffer.renderWidth
    val bh = buffer.renderHeight
    val scaleX = math.min(width / (bw + bufferMargin * 2.0), 1)
    val scaleY = math.min(height / (bh + bufferMargin * 2.0), 1)
    val scale = math.min(scaleX, scaleY)
    innerWidth = (bw * scale).toInt
    innerHeight = (bh * scale).toInt
    x = (width - (innerWidth + bufferMargin * 2)) / 2
    y = (height - (innerHeight + bufferMargin * 2)) / 2
    scale
  }
}

object Screen {
  private final val SelectionColor = 0x803399FF

  /** The selected rows with their first column and the one after their last. */
  def selectedRows(start: (Int, Int), end: (Int, Int), width: Int, height: Int): Seq[(Int, Int, Int)] = {
    val Seq((x0, y0), (x1, y1)) = Seq(start, end).sortBy(_.swap)
    for (y <- y0 to math.min(y1, height - 1)) yield
      (y, if (y == y0) math.min(x0, width) else 0, if (y == y1) math.min(x1 + 1, width) else width)
  }

  /** The text in part of a row, without the blank space after it. */
  def text(charAt: Int => Int, from: Int, to: Int): String = {
    val result = new java.lang.StringBuilder
    var x = from
    while (x < to) {
      val char = charAt(x)
      result.appendCodePoint(char)
      x += FontUtils.wcwidth(char) // Wide characters are followed by a blank cell.
    }
    result.toString.replaceAll(" +$", "")
  }
}

package li.cil.oc.client

import li.cil.oc.util.ExtendedUnicodeHelper
import li.cil.oc.util.FontUtils
import li.cil.oc.util.PackedColor
import li.cil.oc.util.TextBuffer
import org.lwjgl.input.Keyboard

import scala.collection.mutable

/**
 * Shows typed text on the client right away, instead of only after the computer drew it.
 *
 * Computers know nothing about this. The client watches where they draw their cursor, which is a
 * single cell in inverted colors, and what handling a key does to the line it is in. Once a key was
 * echoed the way a line editor does it, the keys after it are drawn ahead of time. Programs that
 * do anything else with their keys never get there, so nothing is predicted for them.
 *
 * What is drawn ahead is written to the client's buffer, so it must be taken out again while
 * updates from the server are applied: wrap those in beforeUpdate and afterUpdate.
 */
// Only inserting and erasing at the cursor is predicted. Moving it, and input fields that
// overwrite or have something to their right, wait for the server. Add them to Line if that's too slow.
class LocalEcho(data: TextBuffer, now: () => Long, onRowChanged: Int => Unit) {

  import LocalEcho._

  /** The line with the cursor as of the last time the computer drew it, without the cursor. */
  private var line: Line = _

  private var row = 0

  /** Keys sent to the computer of which the effect was not seen yet. */
  private val pending = mutable.ArrayBuffer.empty[Key]

  /** Whether the last key was echoed as expected, i.e. whether to draw the pending ones. */
  private var trusted = false

  /** What the computer has in the row that is drawn over. */
  private var hidden: Option[(Array[Int], Array[Short])] = None

  private var cursor: Option[(Int, Int)] = None

  def keyDown(char: Char, code: Int): Unit = code match {
    case Keyboard.KEY_BACK if !Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) && !Keyboard.isKeyDown(Keyboard.KEY_RCONTROL) => erased()
    case Keyboard.KEY_BACK | Keyboard.KEY_TAB | Keyboard.KEY_RETURN | Keyboard.KEY_NUMPADENTER => interrupt()
    case _ if isModifier(code) =>
    // Keys lwjgl3ify does not know, such as AltGr with some keyboard layouts. Programs can't tell them apart.
    case Keyboard.KEY_NONE if char == 0 =>
    // With AltGr lwjgl3ify sends each key twice, first as if it was pressed with control.
    case _ if char > 0 && char < ' ' && Keyboard.isKeyDown(Keyboard.KEY_RMENU) =>
    case _ => typed(char)
  }

  def typed(char: Int): Unit = if (char >= ' ' && char != 127 && FontUtils.wcwidth(char) == 1) send(char) else interrupt()

  def erased(): Unit = send(Erase)

  /** Some other input was sent, no telling what it does. */
  def interrupt(): Unit = send(Unknown)

  private def send(char: Int) {
    hide()
    pending += Key(char, now())
    show()
  }

  /** Stop waiting for keys that had no visible effect. */
  def expire(): Unit = if (pending.nonEmpty && now() - pending.head.time > Timeout) {
    hide()
    pending.clear()
    trusted = false
  }

  def beforeUpdate() {
    hide()
    cursor = None
  }

  /** Tracks what is drawn, because the cursor always gets drawn last. */
  def onSet(col: Int, row: Int, s: String, vertical: Boolean) {
    cursor = if (!vertical && ExtendedUnicodeHelper.length(s) == 1) Some((col, row)) else None
  }

  def onDraw(): Unit = cursor = None

  def afterUpdate() {
    // Without a cursor the computer isn't done yet, so there's nothing to compare to.
    for ((x, y) <- cursor if data.color(y)(x) == PackedColor.pack(data.background, data.foreground, data.format)) {
      val colors = data.color(y).clone()
      colors(x) = PackedColor.pack(data.foreground, data.background, data.format)
      compare(new Line(data.buffer(y).clone(), colors, x, x), y)
    }
    expire()
    show()
  }

  def reset() {
    hide()
    pending.clear()
    trusted = false
    line = null
  }

  private def compare(actual: Line, y: Int) {
    val handled = if (line == null || y != row) None else handledKeys(actual)
    handled match {
      case Some(0) => return // Just the cursor blinking, or a key being released.
      case Some(count) =>
        // A password field shows * for everything, so getting one back does not mean that text is shown.
        val last = pending(count - 1).char
        trusted ||= last >= ' ' && last != '*'
        pending.remove(0, count)
        actual.start = line.start
      case _ =>
        if (pending.nonEmpty) pending.remove(0) // It did something else, most likely this.
        trusted = false
    }
    line = actual
    row = y
  }

  /** The number of keys after which the line looks like this, skipping ones that did something else. */
  private def handledKeys(actual: Line): Option[Int] = {
    if (line.matches(actual)) return Some(0)
    def counts(from: Int) = {
      val expected = line.copy()
      pending.indices.iterator.drop(from).takeWhile(i => expected.handle(pending(i).char)).
        filter(_ => expected.matches(actual)).map(_ + 1)
    }
    val next = if (trusted) counts(0).toStream.headOption else None
    // If the first keys did something else, any after them may have been handled, too. Showing one of
    // those again would be wrong, while not showing one that wasn't handled yet is just slow.
    val known = pending.lastIndexWhere(_.char == Unknown) + 1 until pending.length
    next.orElse(known.flatMap(counts(_)).reduceOption(_ max _))
  }

  private def show(): Unit = if (trusted && row < data.height && line.chars.length == data.width) {
    val expected = line.copy()
    if (pending.takeWhile(key => expected.handle(key.char)).nonEmpty) {
      hidden = Some((data.buffer(row).clone(), data.color(row).clone()))
      val color = expected.colors(expected.x)
      expected.colors(expected.x) = ((color << 8) | ((color >> 8) & 0xFF)).toShort
      draw(expected.chars, expected.colors)
    }
  }

  private def hide(): Unit = for ((chars, colors) <- hidden) {
    hidden = None
    draw(chars, colors)
  }

  private def draw(chars: Array[Int], colors: Array[Short]) {
    Array.copy(chars, 0, data.buffer(row), 0, chars.length)
    Array.copy(colors, 0, data.color(row), 0, colors.length)
    onRowChanged(row)
  }
}

object LocalEcho {
  /** How long to wait for the computer to react to a key, in milliseconds. */
  final val Timeout = 2000

  private final val Erase = -1

  private final val Unknown = -2

  private case class Key(char: Int, time: Long)

  def isModifier(code: Int): Boolean =
    code == Keyboard.KEY_LCONTROL ||
      code == Keyboard.KEY_RCONTROL ||
      code == Keyboard.KEY_LMENU ||
      code == Keyboard.KEY_RMENU ||
      code == Keyboard.KEY_LSHIFT ||
      code == Keyboard.KEY_RSHIFT ||
      code == Keyboard.KEY_LMETA ||
      code == Keyboard.KEY_RMETA

  /** Text can be erased from x back to start, what's before that may be a prompt. */
  private class Line(val chars: Array[Int], val colors: Array[Short], var x: Int, var start: Int) {
    def copy() = new Line(chars.clone(), colors.clone(), x, start)

    def matches(that: Line): Boolean = x == that.x && java.util.Arrays.equals(chars, that.chars)

    /** Returns false if there's no telling what the key does. */
    def handle(char: Int): Boolean = {
      val last = chars.length - 1
      if (char == Erase && x > start) {
        move(x, x - 1, last - x + 1)
        chars(last) = ' '
        x -= 1
        true
      }
      else if (char >= 0 && x < last) {
        move(x, x + 1, last - x)
        chars(x) = char
        x += 1
        true
      }
      else false
    }

    private def move(from: Int, to: Int, count: Int) {
      Array.copy(chars, from, chars, to, count)
      Array.copy(colors, from, colors, to, count)
    }
  }

}

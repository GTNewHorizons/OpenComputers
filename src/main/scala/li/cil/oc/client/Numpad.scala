package li.cil.oc.client

import org.lwjgl.input.Keyboard

/**
 * With lwjgl3ify keys on the numpad have no character, and are the same with and without num lock.
 * This turns them into what they'd be with LWJGL 2, which is what programs expect.
 */
object Numpad {
  /** Set by the lwjgl3ify integration. Without it, only keys pressed without num lock lack a character. */
  var isNumLockOn: () => Boolean = () => false

  /** Whether the current event is for the decimal key. Set by the lwjgl3ify integration, which gets this key without a key code. */
  var isDecimal: () => Boolean = () => false

  private val operators = Map(
    Keyboard.KEY_ADD -> '+',
    Keyboard.KEY_SUBTRACT -> '-',
    Keyboard.KEY_MULTIPLY -> '*',
    Keyboard.KEY_DIVIDE -> '/',
    Keyboard.KEY_NUMPADEQUALS -> '=',
    Keyboard.KEY_NUMPADENTER -> '\r')

  /** The character with num lock, and the key it is without. */
  private val numbers = Map(
    Keyboard.KEY_NUMPAD0 -> ('0', Keyboard.KEY_INSERT),
    Keyboard.KEY_NUMPAD1 -> ('1', Keyboard.KEY_END),
    Keyboard.KEY_NUMPAD2 -> ('2', Keyboard.KEY_DOWN),
    Keyboard.KEY_NUMPAD3 -> ('3', Keyboard.KEY_NEXT),
    Keyboard.KEY_NUMPAD4 -> ('4', Keyboard.KEY_LEFT),
    Keyboard.KEY_NUMPAD5 -> ('5', Keyboard.KEY_NUMPAD5),
    Keyboard.KEY_NUMPAD6 -> ('6', Keyboard.KEY_RIGHT),
    Keyboard.KEY_NUMPAD7 -> ('7', Keyboard.KEY_HOME),
    Keyboard.KEY_NUMPAD8 -> ('8', Keyboard.KEY_UP),
    Keyboard.KEY_NUMPAD9 -> ('9', Keyboard.KEY_PRIOR),
    Keyboard.KEY_DECIMAL -> ('.', Keyboard.KEY_DELETE))

  def translate(char: Char, code: Int): (Char, Int) =
    if (char != 0) (char, code)
    else if (code == Keyboard.KEY_NONE && isDecimal()) translate(char, Keyboard.KEY_DECIMAL)
    else if (operators.contains(code)) (operators(code), code)
    else numbers.get(code) match {
      case Some((number, _)) if isNumLockOn() => (number, code)
      case Some((_, key)) => (char, key)
      case _ => (char, code)
    }
}

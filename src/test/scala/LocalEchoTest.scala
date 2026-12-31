import li.cil.oc.Settings
import li.cil.oc.client.LocalEcho
import li.cil.oc.client.Numpad
import li.cil.oc.client.gui.Screen
import li.cil.oc.util.PackedColor
import li.cil.oc.util.TextBuffer
import li.cil.repack.org.luaj.vm2.LuaValue
import li.cil.repack.org.luaj.vm2.Varargs
import li.cil.repack.org.luaj.vm2.lib.VarArgFunction
import li.cil.repack.org.luaj.vm2.lib.jse.JsePlatform
import org.junit.runner.RunWith
import org.lwjgl.input.Keyboard
import org.scalatest.FunSpec
import org.scalatest.Matchers._
import org.scalatest.junit.JUnitRunner

import scala.collection.mutable
import scala.io.Codec
import scala.io.Source
import scala.util.Random

/** Runs the real OpenOS terminal and editor, with a delay between them and the client's screen. */
@RunWith(classOf[JUnitRunner])
class LocalEchoTest extends FunSpec {
  private val Boot =
    """local gpu, read, invoke, config = ...
      |checkArg = function() end
      |loadfile = function(_, _, env) return config and load(config, "=config", "t", env) end
      |dofile = function(path) return assert(load(read(path), "=" .. path))() end
      |local now, pushed = 0, {}
      |local loaded = {
      |  computer = {uptime = function() return now end, beep = function() end,
      |    pushSignal = function(...) table.insert(pushed, {...}) end,
      |    pullSignal = function(timeout)
      |      if #pushed > 0 then return table.unpack(table.remove(pushed, 1)) end
      |      local signal = table.pack(coroutine.yield())
      |      if signal.n == 0 then now = now + timeout end
      |      return table.unpack(signal, 1, signal.n)
      |    end},
      |  component = {isAvailable = function() return true end, keyboard = {address = "keyboard"}, screen = {address = "screen"}, invoke = invoke},
      |  unicode = {sub = string.sub, len = string.len, wlen = string.len, char = string.char, upper = string.upper,
      |    charWidth = function() return 1 end, isWide = function() return false end,
      |    wtrunc = function(s, n) return s:sub(1, n - 1) end},
      |  buffer = {},
      |  shell = {parse = function(...) return {...}, {} end, resolve = function(path) return path end},
      |  filesystem = {path = function() return "/" end, exists = function(path) return path == "/" end,
      |    isDirectory = function(path) return path == "/" end, get = function() return {isReadOnly = function() return false end} end,
      |    makeDirectory = function() end, name = function(path) return path end},
      |  package = {delay = function(lib, file)
      |    local mt = {}
      |    function mt.__index(tbl, key) mt.__index = nil dofile(file) return tbl[key] end
      |    if lib.internal then setmetatable(lib.internal, mt) end
      |    setmetatable(lib, mt)
      |  end}
      |}
      |function require(name)
      |  loaded[name] = loaded[name] or dofile("/lib/" .. name .. ".lua")
      |  return loaded[name]
      |end
      |local tty = require("tty")
      |loaded.process = {list = {}, info = function() return {data = {window = tty.window, signal = function(name) tty.stream:write(name) end}} end}
      |io = {open = function() end, stdin = {tty = true, stream = tty.stream, readLine = tty.stream.read}}
      |tty.bind(gpu)
      |dofile("/boot/92_keyboard.lua")
      |return coroutine.wrap(function() %s end)""".stripMargin

  private val Shell = """while true do tty.stream:write("# ") tty.stream:write("ran " .. tostring(tty.stream.read())) end"""

  private val Password = """tty.stream:write("Password: ") require("term").read(nil, nil, nil, "*")"""

  private val Edit = """assert(load(read("/bin/edit.lua"), "=edit"))("file")"""

  private val Shift = Keyboard.KEY_LSHIFT

  private val Control = Keyboard.KEY_LCONTROL

  private def readFile(path: String) = {
    val stream = classOf[Settings].getResourceAsStream("/assets/opencomputers/loot/openos" + path)
    try Source.fromInputStream(stream)(Codec.UTF8).mkString finally stream.close()
  }

  private class Computer(program: String, newFormat: => PackedColor.ColorFormat = new PackedColor.HybridFormat, config: String = null) {
    private val width = 60

    private val height = 6

    private def newBuffer = new TextBuffer(width, height, newFormat)

    val server: TextBuffer = newBuffer

    val client: TextBuffer = newBuffer

    var time = 0L

    val echo = new LocalEcho(client, () => time, _ => {})

    /** What was drawn on the server, but not sent to the client yet. */
    val updates = mutable.Queue.empty[() => Unit]

    private val signals = mutable.Queue.empty[Seq[LuaValue]]

    /** What the computer put into the player's clipboard last. */
    var copied = ""

    var canCopy = true

    private val program_ = boot()

    program_.invoke()
    sync()

    private def boot(): LuaValue = {
      val lua = JsePlatform.debugGlobals()
      val gpu = LuaValue.tableOf()
      def function(f: Varargs => Varargs) = new VarArgFunction {
        override def invoke(args: Varargs): Varargs = f(args)
      }
      def draw(change: TextBuffer => Boolean, notify: => Unit): Varargs = {
        if (change(server)) updates += (() => if (change(client)) notify)
        LuaValue.TRUE
      }
      def color(name: String, get: TextBuffer => PackedColor.Color, set: (TextBuffer, PackedColor.Color) => Unit) {
        gpu.set("get" + name, function(_ => LuaValue.valueOf(get(server).value)))
        gpu.set("set" + name, function(args => {
          val old = get(server).value
          val value = PackedColor.Color(args.checkint(1))
          set(server, value)
          updates += (() => set(client, value))
          LuaValue.valueOf(old)
        }))
      }
      color("Foreground", _.foreground, _.foreground = _)
      color("Background", _.background, _.background = _)
      gpu.set("getScreen", function(_ => LuaValue.valueOf("screen")))
      gpu.set("getDepth", function(_ => LuaValue.valueOf(if (server.format.isInstanceOf[PackedColor.SingleBitFormat]) 1 else 8)))
      gpu.set("getViewport", function(_ => LuaValue.varargsOf(LuaValue.valueOf(width), LuaValue.valueOf(height))))
      gpu.set("get", function(args => {
        val (x, y) = (args.checkint(1) - 1, args.checkint(2) - 1)
        val packed = server.color(y)(x)
        LuaValue.varargsOf(Array[LuaValue](LuaValue.valueOf(server.get(x, y).toChar.toString),
          LuaValue.valueOf(PackedColor.unpackForeground(packed, server.format)),
          LuaValue.valueOf(PackedColor.unpackBackground(packed, server.format))))
      }))
      gpu.set("set", function(args => {
        val (x, y, s) = (args.checkint(1) - 1, args.checkint(2) - 1, args.checkjstring(3))
        draw(_.set(x, y, s, vertical = false), echo.onSet(x, y, s, vertical = false))
      }))
      gpu.set("fill", function(args => {
        val Seq(x, y, w, h) = (1 to 4).map(args.checkint)
        val char = args.checkjstring(5).charAt(0)
        draw(_.fill(x - 1, y - 1, w, h, char), echo.onDraw())
      }))
      gpu.set("copy", function(args => {
        val Seq(x, y, w, h, tx, ty) = (1 to 6).map(args.checkint)
        draw(_.copy(x - 1, y - 1, w, h, tx, ty), echo.onDraw())
      }))
      val read = function(args => LuaValue.valueOf(readFile(args.checkjstring(1))))
      val invoke = function(args => {
        args.checkjstring(2) should be("setClipboard")
        if (canCopy) copied = args.checkjstring(3)
        LuaValue.varargsOf(LuaValue.valueOf(canCopy), LuaValue.valueOf("too long"))
      })
      lua.load(Boot.format(program), "=boot").invoke(LuaValue.varargsOf(Array(gpu, read, invoke,
        if (config == null) LuaValue.NIL else LuaValue.valueOf(config)))).arg1
    }

    private def signal(name: String, char: Int, code: Int): Unit =
      signals += Seq(LuaValue.valueOf(name), LuaValue.valueOf("keyboard"), LuaValue.valueOf(char), LuaValue.valueOf(code))

    def key(char: Char) {
      signal("key_down", char, 0)
      echo.typed(char)
    }

    def key(char: Int, code: Int, modifiers: Int*) {
      modifiers.foreach(signal("key_down", 0, _))
      signal("key_down", char, code)
      signal("key_up", char, code)
      modifiers.foreach(signal("key_up", 0, _))
      if (code == Keyboard.KEY_BACK) echo.erased() else echo.interrupt()
    }

    def paste(text: String) {
      for (line <- text.linesWithSeparators) signals += Seq(LuaValue.valueOf("clipboard"), LuaValue.valueOf("keyboard"), LuaValue.valueOf(line))
      echo.interrupt()
    }

    def mouse(name: String, x: Int, y: Int) {
      signals += Seq(LuaValue.valueOf(name), LuaValue.valueOf("screen"), LuaValue.valueOf(x), LuaValue.valueOf(y))
      echo.interrupt()
    }

    def keys(text: String): Unit = text.foreach(key(_))

    /** Let the computer handle a number of keys. */
    def handle(count: Int = signals.length): Unit = for (_ <- 0 until count if signals.nonEmpty) {
      program_.invoke(LuaValue.varargsOf(signals.dequeue().toArray))
    }

    /** Handle everything and show the result. */
    def run() {
      handle()
      sync()
    }

    /** No signal, which makes the cursor blink. */
    def blink(): Unit = program_.invoke()

    def sync(count: Int = updates.length) {
      echo.beforeUpdate()
      for (_ <- 0 until count) updates.dequeue()()
      echo.afterUpdate()
    }

    def shown(row: Int): String = client.lineToString(row).replaceAll(" +$", "")

    /** What is highlighted in each row, on color screens. */
    def selected: Seq[String] = (0 until height).map(y => (0 until width).filter(isSelected(_, y)).
      map(client.get(_, y).toChar).mkString).filter(_.nonEmpty)

    // Everything else is black and white, and the cursor swaps the colors of what is below it.
    def isSelected(x: Int, y: Int): Boolean = Seq(PackedColor.unpackForeground _, PackedColor.unpackBackground _).
      exists(unpack => !Set(0, 0xFFFFFF).contains(unpack(client.color(y)(x), client.format)))

    def isInSync: Boolean = (0 until height).forall(y =>
      client.buffer(y).sameElements(server.buffer(y)) && client.color(y).sameElements(server.color(y)))
  }

  describe("Local echo") {
    for ((name, format) <- Seq("monochrome" -> (() => new PackedColor.SingleBitFormat(0xFFFFFF)), "color" -> (() => new PackedColor.HybridFormat)))
    it(s"shows text typed in the shell on a $name screen before the computer handled it") {
      val computer = new Computer(Shell, format())
      computer.key('l')
      computer.shown(0) should be("#")
      computer.handle()
      computer.sync()
      computer.shown(0) should be("# l")

      computer.keys("s -la")
      computer.shown(0) should be("# ls -la")
      while (!computer.isInSync) {
        computer.handle(1)
        computer.sync()
        computer.shown(0) should be("# ls -la")
      }

      computer.key(8, Keyboard.KEY_BACK)
      computer.shown(0) should be("# ls -l")
      computer.key(13, Keyboard.KEY_RETURN)
      computer.keys("next")
      computer.shown(0) should be("# ls -l")
      computer.handle(4) // Both keys being pressed and released.
      computer.sync()
      computer.isInSync should be(true)
      computer.shown(1) should be("ran ls -l")
      computer.handle(1)
      computer.sync()
      computer.shown(2) should be("# next")
      computer.handle()
      computer.sync()
      computer.isInSync should be(true)
    }
    it("does not erase the prompt") {
      val computer = new Computer(Shell)
      computer.key('a')
      computer.handle()
      computer.sync()
      for (_ <- 0 until 5) computer.key(8, Keyboard.KEY_BACK)
      computer.client.lineToString(0).take(3) should be("#  ")
      computer.handle()
      computer.sync()
      computer.client.lineToString(0).take(3) should be("#  ")
    }
    it("inserts text in the middle of a line in the editor") {
      val computer = new Computer(Edit)
      computer.keys("local  = 1")
      for (_ <- 0 until 4) computer.key(0, Keyboard.KEY_LEFT)
      computer.handle()
      computer.sync()
      computer.key('f')
      computer.handle()
      computer.sync()
      computer.keys("oo")
      computer.shown(0) should be("local foo = 1")
      computer.isInSync should be(false)
      computer.handle()
      computer.sync()
      computer.shown(0) should be("local foo = 1")
      computer.isInSync should be(true)
    }
    it("never shows a password") {
      val computer = new Computer(Password)
      for (char <- "hunter2*s**\bs") {
        if (char == '\b') computer.key(8, Keyboard.KEY_BACK) else computer.key(char)
        computer.shown(0) should fullyMatch regex "Password:( \\**)?"
        computer.run()
        computer.shown(0) should fullyMatch regex "Password: \\*+"
      }

      val fast = new Computer(Password)
      fast.keys("s*")
      fast.handle(1)
      fast.sync()
      fast.key('e')
      fast.shown(0) should be("Password: *")
    }
    it("takes back text the computer does not react to") {
      val computer = new Computer(Shell)
      computer.key('a')
      computer.handle()
      computer.sync()
      computer.key('b')
      computer.shown(0) should be("# ab")
      computer.time += LocalEcho.Timeout + 1
      computer.echo.expire()
      computer.shown(0) should be("# a")
      computer.isInSync should be(true)
    }
    it("does not repeat keys that replaced selected text") {
      def check(keys: (Computer => Unit)*) {
        val computer = new Computer(Shell)
        for (key <- keys) {
          key(computer)
          computer.run()
          computer.isInSync should be(true)
        }
      }
      check(_.keys("text"), _.key(0, Keyboard.KEY_HOME, Shift), _.key('x'), _.key('x'))
      check(_.key('x'), _.key(1, Keyboard.KEY_A, Control), _.key('x'), _.key('x'))
      check(_.keys("a  "), _.key(0, Keyboard.KEY_LEFT), _.key(0, Keyboard.KEY_END, Shift), _.key(' '),
        _.key(8, Keyboard.KEY_BACK), _.key(0, Keyboard.KEY_LEFT), _.key(0, Keyboard.KEY_RIGHT))
      check(_.key(' '), _.key(0, Keyboard.KEY_HOME, Shift), _.key(3, Keyboard.KEY_C, Control), _.key(0, Keyboard.KEY_LEFT),
        _.key(0, Keyboard.KEY_END, Shift), _.key(' '), _.key(8, Keyboard.KEY_BACK), _.key(8, Keyboard.KEY_BACK), _.paste(" "))
    }
    it("always ends up with what the computer shows, whenever updates arrive") {
      val random = new Random(3)
      for (program <- Seq(Shell, Edit); _ <- 0 until 25) {
        val computer = new Computer(program)
        for (_ <- 0 until 150) random.nextInt(14) match {
          case 0 => computer.key(8, Keyboard.KEY_BACK)
          case 1 => computer.key(0, Seq(Keyboard.KEY_LEFT, Keyboard.KEY_RIGHT, Keyboard.KEY_HOME, Keyboard.KEY_UP)(random.nextInt(4)))
          case 2 if random.nextInt(3) == 0 => computer.key(13, Keyboard.KEY_RETURN)
          case 3 => computer.blink()
          case 4 | 5 => computer.handle(1 + random.nextInt(3))
          case 6 | 7 => computer.sync(random.nextInt(computer.updates.length + 1))
          case 8 => computer.sync()
          case 9 => computer.key(0, Seq(Keyboard.KEY_LEFT, Keyboard.KEY_RIGHT, Keyboard.KEY_HOME, Keyboard.KEY_UP)(random.nextInt(4)), Shift)
          case 10 if random.nextInt(3) == 0 => computer.key(1, Keyboard.KEY_A, Control)
          case _ => computer.key("ab "(random.nextInt(3)))
        }
        computer.handle()
        computer.sync()
        computer.time += LocalEcho.Timeout + 1
        computer.echo.expire()
        computer.isInSync should be(true)
      }
    }
  }

  describe("Numpad") {
    it("types numbers with num lock and moves the cursor without") {
      try {
        Numpad.isNumLockOn = () => true
        Numpad.translate(0, Keyboard.KEY_NUMPAD7) should be(('7', Keyboard.KEY_NUMPAD7))
        Numpad.translate(0, Keyboard.KEY_NONE) should be((0, Keyboard.KEY_NONE))
        Numpad.isDecimal = () => true
        Numpad.translate(0, Keyboard.KEY_NONE) should be(('.', Keyboard.KEY_DECIMAL))
        Numpad.isNumLockOn = () => false
        Numpad.translate(0, Keyboard.KEY_NUMPAD7) should be((0, Keyboard.KEY_HOME))
      }
      finally {
        Numpad.isNumLockOn = () => false
        Numpad.isDecimal = () => false
      }
      Numpad.translate(0, Keyboard.KEY_ADD) should be(('+', Keyboard.KEY_ADD))
      Numpad.translate('7', Keyboard.KEY_NUMPAD7) should be(('7', Keyboard.KEY_NUMPAD7))
      Numpad.translate(0, Keyboard.KEY_LEFT) should be((0, Keyboard.KEY_LEFT))
    }
  }

  describe("Selection in OpenOS") {
    it("is copied, replaced and removed in the shell") {
      val computer = new Computer(Shell)
      computer.keys("echo hello world")
      computer.key(0, Keyboard.KEY_LEFT, Control, Shift)
      computer.run()
      computer.selected should be(Seq("world"))
      computer.key(3, Keyboard.KEY_C, Control)
      computer.run()
      computer.copied should be("world")
      computer.selected should be(Seq("world"))
      computer.keys("you")
      computer.run()
      computer.shown(0) should be("# echo hello you")
      computer.selected should be(Seq())

      computer.key(0, Keyboard.KEY_HOME, Shift)
      computer.key(0, Keyboard.KEY_RIGHT, Shift)
      computer.run()
      computer.selected should be(Seq("cho hello you"))
      computer.key(0, Keyboard.KEY_LEFT)
      computer.key(8, Keyboard.KEY_BACK)
      computer.run()
      computer.shown(0) should be("# cho hello you")
      computer.selected should be(Seq())

      computer.key(1, Keyboard.KEY_A, Control)
      computer.key(24, Keyboard.KEY_X, Control)
      computer.run()
      computer.copied should be("cho hello you")
      computer.shown(0) should be("#")

      computer.key(3, Keyboard.KEY_C, Control)
      computer.run()
      computer.shown(0) should be("# ^C")
      computer.shown(1) should be("ran false#")
    }
    it("is not affected by the control characters sent for AltGr") {
      for ((program, start) <- Seq(Shell -> "# ", Edit -> "")) {
        val computer = new Computer(program)
        computer.keys("text")
        computer.key(1, Keyboard.KEY_A, Keyboard.KEY_RMENU)
        computer.key('@')
        computer.run()
        computer.shown(0) should be(start + "text@")

        computer.key(0, Keyboard.KEY_LEFT, Shift)
        for ((char, code) <- Seq(3 -> Keyboard.KEY_C, 5 -> Keyboard.KEY_E, 24 -> Keyboard.KEY_X, 24 -> Keyboard.KEY_8)) computer.key(char, code, Keyboard.KEY_RMENU)
        computer.run()
        computer.copied should be("")
        computer.selected should be(Seq("@"))
        computer.key('{')
        computer.run()
        computer.shown(0) should be(start + "text{")
      }
    }
    it("does not keep Ctrl+Alt+C from interrupting") {
      val computer = new Computer(Shell)
      computer.keys("text")
      computer.key(1, Keyboard.KEY_A, Control)
      computer.key(3, Keyboard.KEY_C, Control, Keyboard.KEY_LMENU)
      computer.run()
      computer.copied should be("")
      computer.shown(0) should include("interrupted")
    }
    it("goes over several rows and lines") {
      val shell = new Computer(Shell)
      shell.keys("a" * 100)
      shell.key(0, Keyboard.KEY_LEFT)
      shell.key(0, Keyboard.KEY_HOME, Shift)
      shell.run()
      shell.selected should be(Seq("a" * 58, "a" * 41))
      shell.key(8, Keyboard.KEY_BACK)
      shell.run()
      shell.shown(0) should be("# a")
      shell.shown(1) should be("")

      val editor = new Computer(Edit)
      editor.paste("local a = 1\n\nprint(a)")
      editor.key(0, Keyboard.KEY_HOME, Shift)
      editor.key(0, Keyboard.KEY_UP, Shift)
      editor.key(0, Keyboard.KEY_LEFT, Shift)
      editor.run()
      editor.selected should be(Seq(" ", " ", "print(a)")) // Line breaks are one cell wide.
      editor.key(3, Keyboard.KEY_C, Control)
      editor.key('x')
      editor.run()
      editor.copied should be("\n\nprint(a)")
      editor.shown(0) should be("local a = 1x")
      editor.shown(1) should be("")
      editor.shown(2) should be("")

      editor.key(1, Keyboard.KEY_A, Control)
      editor.paste("new\ntext")
      editor.run()
      editor.shown(0) should be("new")
      editor.shown(1) should be("text")
      editor.selected should be(Seq())
    }
    it("is made by dragging the mouse") {
      for (program <- Seq(Shell, Edit)) {
        val computer = new Computer(program)
        computer.keys("one two")
        val start = if (program == Shell) 3 else 1
        computer.mouse("touch", start + 4, 1)
        computer.mouse("drag", start + 5, 1)
        computer.mouse("drag", start + 1, 1)
        computer.run()
        computer.selected should be(Seq("ne "))
        computer.mouse("touch", start, 1)
        computer.run()
        computer.selected should be(Seq())
      }
    }
    it("never shows a password") {
      val computer = new Computer(Password)
      computer.keys("hunter2")
      computer.key(1, Keyboard.KEY_A, Control)
      computer.run()
      computer.selected should be(Seq("*" * 7))
    }
    it("is not cut if it could not be copied") {
      for (program <- Seq(Shell, Edit)) {
        val computer = new Computer(program)
        computer.canCopy = false
        computer.keys("text")
        computer.key(1, Keyboard.KEY_A, Control)
        computer.key(24, Keyboard.KEY_X, Control)
        computer.run()
        computer.selected should be(Seq("text"))
        if (program == Edit) computer.shown(5) should startWith("too long ")
      }
    }
    it("shows what was found in the editor, until the next key") {
      val computer = new Computer(Edit)
      computer.keys("a banana")
      computer.key(6, Keyboard.KEY_F, Control)
      computer.keys("na")
      computer.run()
      computer.selected should be(Seq("na"))
      computer.key(13, Keyboard.KEY_RETURN)
      computer.key('x')
      computer.run()
      computer.selected should be(Seq())
      computer.shown(0) should be("a baxnana")
    }
    it("works with older settings of the editor, but does not take keys they use") {
      val computer = new Computer(Edit, config = """keybinds = {left = {{"left"}}, close = {{"control", "x"}}}""")
      computer.keys("text")
      computer.key(1, Keyboard.KEY_A, Control)
      computer.run()
      computer.selected should be(Seq("text"))
      computer.key(24, Keyboard.KEY_X, Control)
      computer.handle(2)
      computer.sync()
      computer.copied should be("")
      computer.shown(5) should be("")
    }
  }

  describe("The editor") {
    it("starts over when cutting lines somewhere else") {
      val computer = new Computer(Edit)
      computer.paste("one\ntwo\nthree")
      computer.key(11, Keyboard.KEY_K, Control)
      computer.key(0, Keyboard.KEY_HOME, Control)
      computer.key(11, Keyboard.KEY_K, Control)
      computer.key(11, Keyboard.KEY_K, Control)
      computer.key(21, Keyboard.KEY_U, Control)
      computer.run()
      (0 until 3).map(computer.shown) should be(Seq("one", "two", ""))
    }
    it("takes the enter key of the numpad for the other one, also with older settings") {
      val computer = new Computer(Edit, config = """keybinds = {newline = {{"enter"}}}""")
      computer.keys("one")
      computer.key(13, Keyboard.KEY_NUMPADENTER)
      computer.keys("two")
      computer.run()
      (0 until 2).map(computer.shown) should be(Seq("one", "two"))
    }
  }

  describe("Selection") {
    it("covers whole rows between the first and last cell, in either direction") {
      val rows = Seq((1, 3, 10), (2, 0, 10), (3, 0, 5))
      Screen.selectedRows((3, 1), (4, 3), 10, 5) should be(rows)
      Screen.selectedRows((4, 3), (3, 1), 10, 5) should be(rows)
      Screen.selectedRows((4, 1), (2, 1), 10, 5) should be(Seq((1, 2, 5)))
    }
    it("skips the blank half of wide characters and trailing blanks") {
      val cells = Array[Int]('a', 0x4E2D, ' ', 'b', ' ', ' ')
      Screen.text(cells(_), 0, cells.length) should be("a\u4E2Db")
    }
  }
}

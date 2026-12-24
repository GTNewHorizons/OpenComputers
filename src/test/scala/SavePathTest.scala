import java.io.IOException

import li.cil.oc.server.fs.FileSystem
import li.cil.oc.util.PlayerUtils
import org.junit.runner.RunWith
import org.scalatest.FlatSpec
import org.scalatest.Matchers._
import org.scalatest.junit.JUnitRunner

@RunWith(classOf[JUnitRunner])
class SavePathTest extends FlatSpec {
  "validatePath" should "resolve paths inside of the root folder" in {
    FileSystem.validatePath("folder/../file.txt") should be("file.txt")
    FileSystem.validatePath("6027c621-7171-4ea1-9fe2-c63e0252d293.bin") should be("6027c621-7171-4ea1-9fe2-c63e0252d293.bin")
  }

  it should "reject paths that leave the root folder" in {
    for (path <- Seq("..", "../file.txt", "folder/../../file.txt", "..\\file.txt", "C:file.txt")) {
      an[IOException] should be thrownBy FileSystem.validatePath(path)
    }
  }

  "asReadOnly" should "accept a file system that failed to load" in {
    FileSystem.asReadOnly(null) should be(null)
  }

  "cleanName" should "only remove path separators" in {
    PlayerUtils.cleanName("Some_Player1") should be("Some_Player1")
    PlayerUtils.cleanName("../../name") should be("....name")
    PlayerUtils.cleanName("..\\name") should be("..name")
  }
}

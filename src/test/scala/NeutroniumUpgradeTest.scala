import com.typesafe.config.ConfigFactory
import li.cil.oc.Settings
import li.cil.oc.api
import li.cil.oc.api.internal
import li.cil.oc.api.network.{Connector, Environment, EnvironmentHost, Visibility}
import li.cil.oc.common.Tier
import li.cil.oc.integration.opencomputers.{DriverNeutroniumCard, DriverUpgradeNeutronium}
import li.cil.oc.server.component.UpgradeNeutronium
import li.cil.oc.server.network.Network
import org.junit.runner.RunWith
import org.scalatest.FlatSpec
import org.scalatest.junit.JUnitRunner
import org.scalatest.mock.MockitoSugar

import scala.io.Codec
import scala.io.Source

@RunWith(classOf[JUnitRunner])
class NeutroniumUpgradeTest extends FlatSpec with MockitoSugar {
  Network.isServer = () => true
  api.API.network = Network

  private val stream = classOf[Settings].getResourceAsStream("/application.conf")
  private val defaults = try Source.fromInputStream(stream)(Codec.UTF8).getLines().mkString("\n") finally stream.close()
  private val settingsField = Settings.getClass.getDeclaredFields.find(_.getType == classOf[Settings]).get
  settingsField.setAccessible(true)
  settingsField.set(Settings, new Settings(ConfigFactory.parseString(defaults).getConfig("opencomputers")))

  private val storageHost = mock[Environment]
  private val upgradeHost = mock[EnvironmentHost]

  private abstract class AdapterHost extends EnvironmentHost with internal.Adapter

  private def newStorage(capacity: Double): Connector = {
    val node = api.Network.newNode(storageHost, Visibility.Network).withConnector(capacity).create()
    api.Network.joinNewNetwork(node)
    node.asInstanceOf[Connector]
  }

  "A Neutronium upgrade" should "refill its network without changing the energy capacity" in {
    val storage = newStorage(1000)
    val upgrade = new UpgradeNeutronium(upgradeHost)
    storage.connect(upgrade.node)

    assert(storage.globalBufferSize == 1000)
    assert(storage.globalBuffer == 1000)

    assert(storage.tryChangeBuffer(-400))
    assert(storage.globalBuffer == 600)

    upgrade.update()
    assert(storage.globalBuffer == 1000)
    assert(storage.globalBufferSize == 1000)
  }

  it should "refill a network after it is merged with another network" in {
    val first = newStorage(1000)
    val upgrade = new UpgradeNeutronium(upgradeHost)
    first.connect(upgrade.node)
    assert(first.tryChangeBuffer(-200))

    val second = newStorage(500)
    assert(second.globalBuffer == 0)

    first.connect(second)
    assert(first.globalBufferSize == 1500)
    assert(first.globalBuffer == 1500)
  }

  "The Neutronium upgrade driver" should "support robots and drones only" in {
    val supported = Seq(
      classOf[internal.Robot],
      classOf[internal.Drone])
    supported.foreach(host => assert(DriverUpgradeNeutronium.supportsHost(host)))

    val unsupported = Seq(
      classOf[internal.Case],
      classOf[internal.Server],
      classOf[internal.Tablet],
      classOf[internal.Microcontroller],
      classOf[AdapterHost])
    unsupported.foreach(host => assert(!DriverUpgradeNeutronium.supportsHost(host)))
  }

  "The Neutronium card driver" should "support computer cases and servers only" in {
    val supported = Seq(
      classOf[internal.Case],
      classOf[internal.Server])
    supported.foreach(host => assert(DriverNeutroniumCard.supportsHost(host)))

    val unsupported = Seq(
      classOf[internal.Robot],
      classOf[internal.Drone],
      classOf[internal.Tablet],
      classOf[internal.Microcontroller],
      classOf[AdapterHost])
    unsupported.foreach(host => assert(!DriverNeutroniumCard.supportsHost(host)))
  }

  "The Neutronium drivers" should "report tier two for both items" in {
    // Both drivers return a fixed tier without inspecting the stack.
    assert(DriverUpgradeNeutronium.tier(null) == Tier.Two)
    assert(DriverNeutroniumCard.tier(null) == Tier.Two)
  }
}

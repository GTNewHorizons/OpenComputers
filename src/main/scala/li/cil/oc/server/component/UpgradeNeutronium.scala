package li.cil.oc.server.component

import java.util

import li.cil.oc.Constants
import li.cil.oc.api.Network
import li.cil.oc.api.driver.DeviceInfo
import li.cil.oc.api.driver.DeviceInfo.DeviceAttribute
import li.cil.oc.api.driver.DeviceInfo.DeviceClass
import li.cil.oc.api.network.{EnvironmentHost, Node, Visibility}
import li.cil.oc.api.prefab

import scala.collection.convert.WrapAsJava._

class UpgradeNeutronium(val host: EnvironmentHost) extends prefab.ManagedEnvironment with DeviceInfo {
  override val node = Network.newNode(this, Visibility.Network).
    withConnector().
    create()

  private final lazy val deviceInfo = Map(
    DeviceAttribute.Class -> DeviceClass.Power,
    DeviceAttribute.Description -> "Neutronium energy supply",
    DeviceAttribute.Vendor -> Constants.DeviceInfo.DefaultVendor,
    DeviceAttribute.Product -> "Neutronium Energy Cell"
  )

  override def getDeviceInfo: util.Map[String, String] = deviceInfo

  override val canUpdate = true

  override def onConnect(connectedNode: Node) {
    super.onConnect(connectedNode)
    refillNetwork()
  }

  override def update() {
    super.update()
    refillNetwork()
  }

  private def refillNetwork() {
    if (node.network != null) {
      val missing = node.globalBufferSize - node.globalBuffer
      if (missing > 0 && !missing.isInfinite) {
        node.changeBuffer(missing)
      }
    }
  }
}

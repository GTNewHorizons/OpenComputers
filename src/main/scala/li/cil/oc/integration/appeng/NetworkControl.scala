package li.cil.oc.integration.appeng

import appeng.api.AEApi
import appeng.api.config.{Actionable, CraftingMode}
import appeng.api.networking.IGridNode
import appeng.api.networking.crafting.{CraftingItemList, ICraftingLink, ICraftingRequester}
import appeng.api.networking.crafting.{CraftingItemList, ICraftingLink}
import appeng.api.networking.security.{BaseActionSource, IActionHost, MachineSource}
import appeng.api.networking.storage.IBaseMonitor
import appeng.api.storage.data.{IAEFluidStack, IAEItemStack, IAEStack, IItemList}
import appeng.api.storage.{IMEInventory, IMEMonitor, IMEMonitorHandlerReceiver}
import appeng.api.util.AECableType
import appeng.me.cache.CraftingGridCache
import appeng.me.cluster.implementations.CraftingCPUCluster
import appeng.me.helpers.IGridProxyable
import appeng.tile.crafting.TileCraftingMonitorTile
import appeng.util.item.{AEFluidStack, AEItemStack}
import appeng.util.{IterationCounter, Platform}
import li.cil.oc.OpenComputers
import li.cil.oc.api.Persistable
import li.cil.oc.api.machine.{Arguments, Callback, Context}
import li.cil.oc.api.network.{ManagedEnvironment, Node}
import li.cil.oc.api.prefab.AbstractValue
import li.cil.oc.common.EventHandler
import li.cil.oc.integration.Mods
import li.cil.oc.integration.ae2fc.Ae2FcUtil
import li.cil.oc.integration.appeng.NetworkControl._
import li.cil.oc.integration.appeng.internal.SubscriptionBase
import li.cil.oc.integration.ec.ECUtil
import li.cil.oc.util.ExtendedArguments._
import li.cil.oc.util.ResultWrapper._
import li.cil.oc.util.{AE2Bridge, DatabaseAccess}
import net.minecraft.item.{Item, ItemStack}
import net.minecraft.nbt.{JsonToNBT, NBTTagCompound}
import net.minecraft.tileentity.TileEntity
import net.minecraft.world.World
import net.minecraftforge.common.DimensionManager
import net.minecraftforge.fluids.{FluidRegistry, FluidStack}

import java.lang
import javax.annotation.Nonnull
import scala.collection.convert.WrapAsJava._
import scala.collection.convert.WrapAsScala._
import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.language.existentials
import scala.reflect.ClassTag

case class ControllerPosition(dimension: Int, x: Int, y: Int, z: Int) {
  def controllerIn(world: World): Option[TileEntity with IGridProxyable with IActionHost] =
    world.getTileEntity(x, y, z) match {
      case t: TileEntity with IGridProxyable with IActionHost => Some(t)
      case _ => None
    }

  def save(nbt: NBTTagCompound): Unit = {
    nbt.setInteger("dimension", dimension)
    nbt.setInteger("x", x)
    nbt.setInteger("y", y)
    nbt.setInteger("z", z)
  }
}

object ControllerPosition {
  def of(controller: TileEntity): ControllerPosition =
    ControllerPosition(controller.getWorldObj.provider.dimensionId, controller.xCoord, controller.yCoord, controller.zCoord)

  def load(nbt: NBTTagCompound): Option[ControllerPosition] =
    if (nbt.hasKey("dimension")) Some(ControllerPosition(nbt.getInteger("dimension"), nbt.getInteger("x"), nbt.getInteger("y"), nbt.getInteger("z")))
    else None
}

//noinspection ScalaUnusedSymbol
// Note to self: this class is used by ExtraCells (and potentially others), do not rename / drastically change it.
trait AETypes {
  type AEStack = IAEStack[T] forSome {type T <: IAEStack[T]}
}

trait NetworkControl[AETile >: Null <: TileEntity with IGridProxyable with IActionHost] extends AETypes with Persistable with ManagedEnvironment {
  def tile: AETile

  def node: Node

  private def allItems: IItemList[IAEItemStack] = tile.getProxy.getStorage.getItemInventory.getStorageList

  private def getAvailableItem(@Nonnull request: IAEItemStack, iteration: Int = IterationCounter.fetchNewId()): IAEItemStack = tile.getProxy.getStorage.getItemInventory.getAvailableItem(request, iteration)

  private def allFluids: IItemList[IAEFluidStack] = tile.getProxy.getStorage.getFluidInventory.getStorageList

  private def getAvailableFluid(@Nonnull request: IAEFluidStack, iteration: Int = IterationCounter.fetchNewId()): IAEFluidStack = tile.getProxy.getStorage.getFluidInventory.getAvailableItem(request, iteration)

  @Callback(doc = "function():table -- Get a list of tables representing the available CPUs in the network.")
  def getCpus(context: Context, args: Arguments): Array[AnyRef] = {
    val buffer = new mutable.ListBuffer[Map[String, Any]]
    var index = 0
    tile.getProxy.getCrafting.getCpus.foreach(cpu => {
      buffer.append(Map(
        "name" -> cpu.getName,
        "storage" -> cpu.getAvailableStorage,
        "coprocessors" -> cpu.getCoProcessors,
        "busy" -> cpu.isBusy,
        "cpu" -> new Cpu(tile, index, cpu.asInstanceOf[CraftingCPUCluster])
      ))
      index += 1
    })
    result(buffer.toArray)
  }

  @Callback(doc = "function(detail:table[, type:string]):table -- Get a known recipe. This can be used to issue crafting requests.\n" + DocHelper.DeprecatedType + DocHelper.AllTypesDetail)
  def getCraftable(context: Context, args: Arguments): Array[AnyRef] = {
    val table = args.checkTable(0)
    val tp = if (args.isString(1)) args.checkString(1)
    else table.get("type") match {
      case str: String => str
      case _ => throw new IllegalArgumentException("Invalid detail table: Missing or invalid 'type' key")
    }
    val stack = AEStackFactory.parse(tp, table).asInstanceOf[AEStack]
    val monitor = tile.getProxy.getStorage.getMEMonitor(stack.getStackType).asInstanceOf[IMEMonitor[AEStack]]
    if (monitor != null) {
      val s = monitor.getAvailableItem(stack, IterationCounter.fetchNewId())
      if (s != null && s.isCraftable) result(new Craftable(tile, asCraft(s, tile)))
      else result(null)
    }
    else {
      result(null)
    }
  }

  @Callback(doc = "function([filter:table]):table -- Get a list of known item recipes. These can be used to issue crafting requests.")
  def getCraftables(context: Context, args: Arguments): Array[AnyRef] = {
    val filter = args.optTable(0, Map.empty[AnyRef, AnyRef]).collect {
      case (key: String, value: AnyRef) => (key, value)
    }

    val builder = mutable.ArrayBuilder.make[AnyRef]
    val types = AEStackFactory.getRegisteredTypes
    types.foreach { tp =>
      val monitor = tile.getProxy.getStorage.getMEMonitor(tp)
      if (monitor != null) {
        val storageList = monitor.getStorageList
        val it = storageList.iterator()

        while (it.hasNext) {
          val s = it.next().asInstanceOf[AEStack]
          if (s.isCraftable) {
            val c = asCraft(s, tile)
            if (matches(convert(c, tile), filter)) {
              builder += new Craftable(tile, c)
            }
          }
        }
      }
    }

    result(builder.result())
  }

  @Callback(doc = "function(detail:table):table -- Retrieves a stored resource from the network.\n" + DocHelper.AllTypesDetail + "Tip: You can directly pass tables returned by other APIs.")
  def getResourceInNetwork(context: Context, args: Arguments): Array[AnyRef] = {
    val table = args.checkTable(0)
    val tp = table.get("type") match {
      case str: String => str
      case _ => throw new IllegalArgumentException("Invalid detail table: Missing or invalid 'type' key")
    }
    val stack = AEStackFactory.parse(tp, table).asInstanceOf[AEStack]
    val monitor = tile.getProxy.getStorage.getMEMonitor(stack.getStackType).asInstanceOf[IMEMonitor[AEStack]]
    if (monitor != null) {
      result(monitor.getAvailableItem(stack, IterationCounter.fetchNewId()))
    }
    else {
      result(null)
    }
  }

  @Callback(doc = "function([filter:table]):table -- Get a list of the stored items in the network.")
  def getItemsInNetwork(context: Context, args: Arguments): Array[AnyRef] = {
    val filter = args.optTable(0, Map.empty[AnyRef, AnyRef]).collect {
      case (key: String, value: AnyRef) => (key, value)
    }
    result(allItems
      .view
      .map(item => convert(item, tile))
      .filter(hash => matches(hash, filter))
      .toArray)
  }

  @Callback(doc = "[DEPRECATED] Use getResourceInNetwork instead.\nfunction(name:string|id:number[, damage:number[, nbt:string]]):table OR function(detail:table):table -- Retrieves the stored item in the network by its unlocalized name. For the first format, 'nbt' expects an SNBT string.\n" + DocHelper.ItemTableOnlyDetail)
  def getItemInNetwork(context: Context, args: Arguments): Array[AnyRef] = {
    val aeItemStack = if (args.isTable(0)) {
      AEStackFactory.parse[IAEItemStack](args.checkTable(0))
    }
    else {
      val item = if (args.isString(0)) Item.itemRegistry.getObject(args.checkString(0))
      else Item.itemRegistry.getObjectById(args.checkInteger(0))
      if (item == null) {
        return result(null)
      }

      val itemStack = new ItemStack(item.asInstanceOf[Item])
      itemStack.setItemDamage(args.optInteger(1, 0))

      // The obfuscated method turns a json string into an NBTBase.
      val nbtBase = JsonToNBT.func_150315_a(args.optString(2, "{}"))
      itemStack.setTagCompound(nbtBase.asInstanceOf[NBTTagCompound])
      AEItemStack.create(itemStack)
    }
    val availableItem = getAvailableItem(aeItemStack)
    result(if (availableItem != null) convert(availableItem, tile) else null)
  }

  @Callback(doc = "function(filter:table):table -- Get a list of the stored items in the network matching the filter. Filter is an Array of Item IDs")
  def getItemsInNetworkById(context: Context, args: Arguments): Array[AnyRef] = {
    val table = args.checkTable(0)

    val itemFilterSet = mutable.LinkedHashSet.empty[Item]
    for (i <- 0 until table.size()) {
      table.get(i + 1) match {
        case itemNumberId: Number => itemFilterSet += Item.itemRegistry.getObjectById(itemNumberId.intValue()).asInstanceOf[Item]
        case itemStringId: String => itemFilterSet += Item.itemRegistry.getObject(itemStringId).asInstanceOf[Item]
        case other: Any => throw new IllegalArgumentException(s"bad argument in filter table at index ${i + 1} (number or string expected)")
      }
    }
    result(allItems
      .view
      .filter(item => itemFilterSet.contains(item.getItem))
      .map(item => convert(item, tile))
      .toArray)
  }

  @Callback(doc = "[DEPRECATED] Use getResourceInNetwork instead.\nfunction([name:string]):table OR function(detail:table):table -- Get a list of the stored fluids in the network.\n" + DocHelper.FluidTableOnlyDetail)
  def getFluidInNetwork(context: Context, args: Arguments): Array[AnyRef] = {
    val aeFluidStack = if (args.isTable(0)) {
      AEStackFactory.parse[IAEFluidStack](args.checkTable(0))
    } else {
      val fluid = FluidRegistry.getFluid(args.checkString(0))
      if (fluid == null) return null
      AEFluidStack.create(new FluidStack(fluid, 0))
    }
    val availableItem = getAvailableFluid(aeFluidStack)
    result(if (availableItem != null) convert(availableItem, tile) else null)
  }

  @Callback(doc = "function():userdata -- Get an iterator object for the list of the items in the network. ")
  def allItems(context: Context, args: Arguments): Array[AnyRef] = {
    result(new ItemNetworkContents(tile))
  }

  @Callback(doc = "function(filter:table, dbAddress:string[, startSlot:number[, count:number]]): Boolean -- Store items in the network matching the specified filter in the database with the specified address.")
  def store(context: Context, args: Arguments): Array[AnyRef] = {
    val filter = args.checkTable(0).collect {
      case (key: String, value: AnyRef) => (key, value)
    }
    DatabaseAccess.withDatabase(node, args.checkString(1), database => {
      val items = allItems
        .collect { case aeItem if matches(convert(aeItem, tile), filter) => aeItem }.toArray
      val offset = args.optSlot(database.data, 2, 0)
      val count = args.optInteger(3, Int.MaxValue) min (database.size - offset) min items.length
      var slot = offset
      for (i <- 0 until count) {
        val stack = Option(items(i)).map(_.asInstanceOf[IAEItemStack].getItemStack.copy()).orNull
        while (database.getStackInSlot(slot) != null && slot < database.size) slot += 1
        if (database.getStackInSlot(slot) == null) {
          database.setStackInSlot(slot, stack)
        }
      }
      result(true)
    })
  }

  private def isFluidVisible(stack: IAEFluidStack) =
    if (Mods.ExtraCells.isAvailable) ECUtil.canSeeFluidInNetwork(stack)
    else if (Mods.Ae2Fc.isAvailable) Ae2FcUtil.canSeeFluidInNetwork(stack)
    else true

  @Callback(doc = "function():table -- Get a list of the stored fluids in the network.")
  def getFluidsInNetwork(context: Context, args: Arguments): Array[AnyRef] =
    result(allFluids
      .view
      .filter(isFluidVisible)
      .map(fs => convert(fs, tile))
      .toArray)

  @Callback(doc = "function():number -- Get the average power injection into the network.")
  def getAvgPowerInjection(context: Context, args: Arguments): Array[AnyRef] =
    result(tile.getProxy.getEnergy.getAvgPowerInjection)

  @Callback(doc = "function():number -- Get the average power usage of the network.")
  def getAvgPowerUsage(context: Context, args: Arguments): Array[AnyRef] =
    result(tile.getProxy.getEnergy.getAvgPowerUsage)

  @Callback(doc = "function():number -- Get the idle power usage of the network.")
  def getIdlePowerUsage(context: Context, args: Arguments): Array[AnyRef] =
    result(tile.getProxy.getEnergy.getIdlePowerUsage)

  @Callback(doc = "function():number -- Get the maximum stored power in the network.")
  def getMaxStoredPower(context: Context, args: Arguments): Array[AnyRef] =
    result(tile.getProxy.getEnergy.getMaxStoredPower)

  @Callback(doc = "function():number -- Get the stored power in the network. ")
  def getStoredPower(context: Context, args: Arguments): Array[AnyRef] =
    result(tile.getProxy.getEnergy.getStoredPower)

  private def matches(stack: java.util.HashMap[String, AnyRef], filter: scala.collection.mutable.Map[String, AnyRef]): Boolean = {
    if (stack == null) return false
    filter.forall {
      case (key: String, value: AnyRef) =>
        val stack_value = stack.get(key)
        if (stack_value == null) false
        else (value, stack_value) match {
          case (number: Number, stack_number: Number) => number.intValue() == stack_number.intValue()
          case (arr: Array[Byte], stack_arr: Array[Byte]) => arr.sameElements(stack_arr)
          case (str: String, stack_arr: Array[Byte]) => str.equals(stack_arr.mkString)
          case (_, _) => value.toString.equals(stack_value.toString)
        }
    }
  }

  private val itemSubscription: SubscriptionBase[IAEItemStack] = new SubscriptionBase[IAEItemStack] {
    implicit val tag: ClassTag[IAEItemStack] = ClassTag(classOf[IAEItemStack])

    override def event_name: String = "network_item_changed"

    override def tile: TileEntity with IGridProxyable = NetworkControl.this.tile

    override def node: Node = NetworkControl.this.node
  }

  private val fluidSubscription: SubscriptionBase[IAEFluidStack] = new SubscriptionBase[IAEFluidStack] {
    implicit val tag: ClassTag[IAEFluidStack] = ClassTag(classOf[IAEFluidStack])

    override def event_name: String = "network_fluid_changed"

    override def tile: TileEntity with IGridProxyable = NetworkControl.this.tile

    override def node: Node = NetworkControl.this.node
  }

  abstract override def load(nbt: NBTTagCompound): Unit = {
    super.load(nbt)
    itemSubscription.load(nbt)
    fluidSubscription.load(nbt)
  }

  abstract override def save(nbt: NBTTagCompound): Unit = {
    super.save(nbt)
    itemSubscription.save(nbt)
    fluidSubscription.save(nbt)
  }

  abstract override def onDisconnect(node: Node): Unit = {
    super.onDisconnect(node)
    itemSubscription.setSubscribe(false)
    fluidSubscription.setSubscribe(false)
  }

  @Callback(doc = """function(enabled: bool): nil -- Enable or disable subscription to the "network_fluid_changed" event.""")
  def setFluidEventSubscription(context: Context, args: Arguments): Array[AnyRef] = {
    fluidSubscription.setSubscribe(args.checkBoolean(0))
    null
  }

  @Callback(doc = """function(): boolean -- Returns whether the "network_fluid_changed" event subscription is currently enabled.""", direct = true)
  def isFluidEventSubscription(context: Context, args: Arguments): Array[AnyRef] = {
    result(fluidSubscription.getSubscribe)
  }

  @Callback(doc = """function(enabled: bool): nil -- Enable or disable subscription to the "network_item_changed" event.""")
  def setItemEventSubscription(context: Context, args: Arguments): Array[AnyRef] = {
    itemSubscription.setSubscribe(args.checkBoolean(0))
    null
  }

  @Callback(doc = """function(): boolean -- Returns whether the "network_item_changed" event subscription is currently enabled.""", direct = true)
  def isItemEventSubscription(context: Context, args: Arguments): Array[AnyRef] = {
    result(itemSubscription.getSubscribe)
  }
}

object NetworkControl extends AETypes {

  //noinspection ScalaUnusedSymbol
  private class Craftable(var controller: TileEntity with IGridProxyable with IActionHost, var stack: AEStack) extends AbstractValue {
    def this() = this(null, null)

    // ----------------------------------------------------------------------- //

    @Callback(doc = "function():table -- Returns the item stack representation of the crafting result.")
    def getStack(context: Context, args: Arguments): Array[AnyRef] = result(stack)

    @Callback(doc = "function([amount:number[, prioritizePower:boolean[, cpuName:string[, ignoreMissing:boolean[, lite:boolean]]]]]):userdata -- Requests the item to be crafted, returning an object that allows tracking the crafting status.")
    def request(context: Context, args: Arguments): Array[AnyRef] = {
      if (controller == null || controller.isInvalid) {
        return result(Unit, "no controller")
      }

      val count = args.optLong(0, 1)
      val request = stack.copy
      request.setStackSize(count)

      val craftingGrid = controller.getProxy.getCrafting.asInstanceOf[CraftingGridCache]
      val source = new MachineSource(controller)
      val craftingMode = if (args.optBoolean(3, false)) CraftingMode.IGNORE_MISSING else CraftingMode.STANDARD
      val lite = args.optBoolean(4, craftingGrid.getLiteCraftingDefault)
      val future = craftingGrid.beginCraftingJob(controller.getWorldObj, controller.getProxy.getGrid, source, request, craftingMode, lite, null)
      val prioritizePower = args.optBoolean(1, true)
      val cpuName = args.optString(2, "")
      val cpu = if (cpuName.nonEmpty) {
        controller.getProxy.getCrafting.getCpus.collectFirst({
          case c if cpuName.equals(c.getName) => c
        }).orNull
      } else null

      val status = new CraftingStatus()
      Future {
        try {
          while (!future.isDone) {
            Thread.sleep(10)
          }

          val job = future.get()

          if (future.isCancelled) {
            status.fail("missing resources")
          } else {
            EventHandler.scheduleServer(() => {
              // Not Craftable.this: see RequestedJobs.
              val requester = RequestedJobs.requester(controller)
              val link = craftingGrid.submitJob(job, requester, cpu, prioritizePower, source)
              if (link != null) {
                RequestedJobs.add(requester, link)
                status.setLink(link)
              }
              else {
                status.fail("missing resources?")
              }
            })
          }
        }
        catch {
          case e: Exception =>
            OpenComputers.log.debug("Error submitting job to AE2.", e)
            status.fail(e.toString)
        }
      }

      result(status)
    }

    // ----------------------------------------------------------------------- //

    override def load(nbt: NBTTagCompound): Unit = {
      super.load(nbt)
      if (nbt.hasKey("StackType")) {
        stack = Platform.readStackNBT(nbt, true).asInstanceOf[AEStack]
      }
      else {
        stack = AEItemStack.loadItemStackFromNBT(nbt)
      }
      loadController(nbt, c => controller = c)
    }

    override def save(nbt: NBTTagCompound): Unit = {
      super.save(nbt)
      Platform.writeStackNBT(stack, nbt, true)
      saveController(controller, nbt)
    }
  }

  //noinspection ScalaUnusedSymbol
  private class Cpu(var controller: TileEntity with IGridProxyable, var index: Int, var cpu: CraftingCPUCluster) extends AbstractValue {
    def this() = this(null, 0, null)

    @Callback(doc = "function():boolean -- Cancel this CPU current crafting job.")
    def cancel(context: Context, args: Arguments): Array[AnyRef] = {
      if (!getCpu.isBusy)
        result(false)
      else {
        getCpu.cancel()
        result(true)
      }
    }

    @Callback(doc = "function():boolean -- Is cpu active?")
    def isActive(context: Context, args: Arguments): Array[AnyRef] = {
      result(getCpu.isActive)
    }

    @Callback(doc = "function():boolean -- Is cpu busy?")
    def isBusy(context: Context, args: Arguments): Array[AnyRef] = {
      result(getCpu.isBusy)
    }

    @Callback(doc = "function():table -- Get currently crafted items.")
    def activeItems(context: Context, args: Arguments): Array[AnyRef] = {
      val list = AEApi.instance.storage.createAEStackList().asInstanceOf[IItemList[AEStack]]
      AE2Bridge.getModernListOfItem(getCpu, list, CraftingItemList.ACTIVE)
      result(list.map(item => convert(item, controller)).toArray)
    }

    @Callback(doc = "function():table -- Get pending items.")
    def pendingItems(context: Context, args: Arguments): Array[AnyRef] = {
      val list = AEApi.instance.storage.createAEStackList().asInstanceOf[IItemList[AEStack]]
      AE2Bridge.getModernListOfItem(getCpu, list, CraftingItemList.PENDING)
      result(list.map(item => convert(item, controller)).toArray)
    }

    @Callback(doc = "function():table -- Get stored items.")
    def storedItems(context: Context, args: Arguments): Array[AnyRef] = {
      val list = AEApi.instance.storage.createAEStackList().asInstanceOf[IItemList[AEStack]]
      AE2Bridge.getModernListOfItem(getCpu, list, CraftingItemList.STORAGE)
      result(list.map(item => convert(item, controller)).toArray)
    }

    @Callback(doc = "function():table -- Get crafting final output.")
    def finalOutput(context: Context, args: Arguments): Array[AnyRef] = {
      val monitor = getCpu.getTiles.find(t => t.isInstanceOf[TileCraftingMonitorTile])
      if (monitor.isEmpty)
        result(null, "No crafting monitor")
      else {
        val aeStack = monitor.get.asInstanceOf[TileCraftingMonitorTile].getJobProgress
        if (aeStack == null)
          result(null, "Nothing is crafted")
        else
          result(aeStack)
      }
    }

    private def getCpu = {
      if (cpu == null && controller != null) {
        var i = 0
        for (c <- controller.getProxy.getCrafting.getCpus) {
          if (i == index) {
            cpu = c.asInstanceOf[CraftingCPUCluster]
          }
          i += 1
        }
      }
      if (cpu == null)
        throw new Exception("Broken CPU cluster")
      cpu
    }

    override def save(nbt: NBTTagCompound): Unit = {
      super.save(nbt)
      nbt.setInteger("index", index)
      saveController(controller, nbt)
    }

    override def load(nbt: NBTTagCompound): Unit = {
      super.load(nbt)
      index = nbt.getInteger("index")
      loadController(nbt, c => controller = c)
    }
  }

  //noinspection ScalaUnusedSymbol
  private class CraftingStatus extends AbstractValue {
    private var isComputing = true
    private var link: Option[ICraftingLink] = None
    private var failed = false
    private var reason = "no link"
    private var craftId: Option[String] = None
    // Some(canceled) once ended.
    private var ended: Option[Boolean] = None
    private var lost = false

    def setLink(value: ICraftingLink): Unit = {
      isComputing = false
      link = Option(value)
    }

    def fail(reason: String): Unit = {
      isComputing = false
      failed = true
      this.reason = s"request failed ($reason)"
    }

    private def jobId: Option[String] = link.map(_.getCraftingID).orElse(craftId)

    // Once we hold the link, AE2 (or RequestedJobs) marks it done or canceled.
    private def linkOutcome: Option[Boolean] =
      ended.orElse(link.filter(l => l.isDone || l.isCanceled).map(_.isCanceled))

    private def outcome: Option[Boolean] = {
      resolve()
      ended = linkOutcome
      ended
    }

    // After a load, pick the link back up while the server still keeps the job.
    private def resolve(): Unit = if (link.isEmpty && ended.isEmpty) craftId.foreach(id => RequestedJobs.state(id) match {
      case RequestedJobs.Running(l) => link = Some(l)
      // Ended while this computer was unloaded, so how it ended is unknown.
      case RequestedJobs.Gone =>
        ended = Some(true)
        lost = true
      case RequestedJobs.Unavailable =>
    })

    @Callback(doc = "function():boolean -- Get whether the crafting request is currently computing.")
    def isComputing(context: Context, args: Arguments): Array[AnyRef] = result(isComputing)

    @Callback(doc = "function():boolean -- Get whether the crafting request has failed.")
    def hasFailed(context: Context, args: Arguments): Array[AnyRef] = result(failed, reason)

    @Callback(doc = "function():boolean -- Get whether the crafting request has been canceled. Returns true, \"job lost\" if the job ended while the computer was unloaded and its outcome is unknown.")
    def isCanceled(context: Context, args: Arguments): Array[AnyRef] = {
      if (isComputing) return result(false, "computing")
      if (jobId.isEmpty) return result(failed, reason)
      outcome.fold(result(false))(canceled => if (lost) result(true, "job lost") else result(canceled))
    }

    @Callback(doc = "function():boolean -- Get whether the crafting request is done.")
    def isDone(context: Context, args: Arguments): Array[AnyRef] = {
      if (isComputing) return result(false, "computing")
      if (jobId.isEmpty) return result(!failed, reason)
      outcome.fold(result(false))(canceled => result(!canceled))
    }

    override def save(nbt: NBTTagCompound): Unit = {
      super.save(nbt)
      jobId match {
        case Some(id) =>
          nbt.setString("craftId", id)
          linkOutcome.foreach(canceled => {
            nbt.setBoolean("ended", true)
            nbt.setBoolean("canceled", canceled)
            nbt.setBoolean("lost", lost)
          })
        case _ =>
          nbt.setBoolean("failed", true)
          if (reason != null) {
            nbt.setString("reason", reason)
          }
      }
    }

    override def load(nbt: NBTTagCompound): Unit = {
      super.load(nbt)
      isComputing = false
      if (nbt.hasKey("craftId")) {
        craftId = Some(nbt.getString("craftId"))
        if (nbt.getBoolean("ended")) ended = Some(nbt.getBoolean("canceled"))
        lost = nbt.getBoolean("lost")
        EventHandler.scheduleServer(() => resolve())
      }
      else {
        failed = nbt.getBoolean("failed")
        if (failed && nbt.hasKey("reason")) {
          reason = nbt.getString("reason")
        }
      }
    }
  }

  //noinspection ConvertNullInitializerToUnderscore
  // Note: only IAEItemStack use the ConcurrentSkipListSet, and this has performance issues.
  // Because AE2 storage doesn't support indexed access, but OC requires it for iteration.
  // Creating a full snapshot for large networks to bridge this gap will introduce significant memory overhead and server-side lag.
  private abstract class NetworkContents[T <: IAEStack[T] : ClassTag](var controller: TileEntity with IGridProxyable with IActionHost) extends AbstractValue with IMEMonitorHandlerReceiver[T] {
    def this() = this(null)

    private def getMonitor: Option[IMEMonitor[T]] = AEUtil.getMonitor[T](controller)

    private var items: IItemList[T] = null
    private var itemIterator: java.util.Iterator[T] = null
    private var index = 0

    private def updateItems(): Unit = {
      val list: Option[IItemList[T]] = getMonitor.map(_.getStorageList)
      items = list.orNull
      if (items != null) {
        itemIterator = items.toSorted.iterator
        itemIterator.drop(index)
      }
    }

    updateItems()
    getMonitor.foreach(_.addListener(this, null))

    override def call(context: Context, arguments: Arguments): Array[AnyRef] = {
      if (controller == null || itemIterator == null)
        return null
      if (!itemIterator.hasNext)
        return null
      index += 1
      result(itemIterator.next())
    }

    override def load(nbt: NBTTagCompound): Unit = {
      super.load(nbt)
      index = nbt.getInteger("index")
      loadController(nbt, c => controller = c)
    }

    override def save(nbt: NBTTagCompound): Unit = {
      super.save(nbt)
      nbt.setInteger("index", index)
      saveController(controller, nbt)
    }

    private var valid = true

    override def dispose(context: Context): Unit = {
      valid = false
    }

    override def isValid(verificationToken: Any): Boolean = valid

    override def onListUpdate(): Unit = {
      updateItems()
    }

    override def postChange(monitor: IBaseMonitor[T], change: lang.Iterable[T], actionSource: BaseActionSource): Unit = {
      updateItems()
    }

    override def toString = "{IAEStack Array}"
  }

  private def asCraft(stack: AEStack, tile: TileEntity with IGridProxyable): AEStack = {
    val outputOpt = tile.getProxy.getCrafting.getCraftingFor(stack, null, 0, tile.getWorldObj).view.map(a => a.getAEOutputs.find(_.isSameType(stack)).get).headOption
    outputOpt match {
      case Some(output) => output.asInstanceOf[AEStack]
      case None =>
        val result = stack.copy()
        result.setStackSize(0)
        result
    }
  }

  private def hashConvert(value: java.util.HashMap[AnyRef, AnyRef]) = {
    val hash = new java.util.HashMap[String, AnyRef](((value.size() + 1) / 0.75).toInt)
    val it = value.entrySet().iterator()
    while (it.hasNext) {
      val entry = it.next()
      val k = entry.getKey
      val v = entry.getValue
      k match {
        case str: String =>
          hash.put(str, v)
        case _ =>
      }
    }
    hash
  }

  def convert(aeItem: AEStack, tile: TileEntity with IGridProxyable): java.util.HashMap[String, AnyRef] = {
    val converted = new java.util.HashMap[AnyRef, AnyRef]()
    try AEStackFactory.convert(aeItem, converted) catch {
      case t: Throwable => OpenComputers.log.warn("Type converter threw an exception.", t)
    }
    hashConvert(converted)
  }

  private def loadController(nbt: NBTTagCompound, f: TileEntity with IGridProxyable with IActionHost => Unit): Unit =
    ControllerPosition.load(nbt).foreach(position => EventHandler.scheduleServer(() => {
      Option(DimensionManager.getWorld(position.dimension)).flatMap(position.controllerIn).foreach(f)
    }))

  private def saveController(controller: TileEntity, nbt: NBTTagCompound): Unit = {
    if (controller != null && !controller.isInvalid) {
      ControllerPosition.of(controller).save(nbt)
    }
  }


  private class ItemNetworkContents(controller: TileEntity with IGridProxyable with IActionHost) extends NetworkContents[IAEItemStack](controller) {
    def this() = this(null)
  }
}

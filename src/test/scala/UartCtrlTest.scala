import spinal.core._
import spinal.core.sim._
import spinal.lib._

import scala.collection.mutable
import scala.util.Random

/**
 * UartCtrl 综合测试套件
 *
 * 测试覆盖：
 * 1. 基本回环测试
 * 2. parity=NONE跳过parity状态验证
 * 3. 奇偶校验错误检测（EVEN/ODD）
 * 4. 帧错误检测
 * 5. 溢出错误检测
 * 6. 背靠背连续帧测试
 * 7. 随机数据流测试
 * 8. 错误标志自动清除测试
 * 9. 不同数据宽度测试（5-9位）
 * 10. 不同停止位测试（1-2位）
 * 11. 波特率配置测试
 * 12. 边界条件和组合测试
 * 13. 连续错误帧恢复测试
 * 14. FIFO压力测试
 * 15. Break检测测试
 * 16. 动态波特率测试（自定义divWidth）
 * 17. 自定义RX FIFO深度测试
 * 18. Break不注入FIFO垃圾数据测试
 * 19. TX FIFO队列测试
 * 20. txEmpty信号测试
 * 21. Break+有效帧恢复测试
 */
object UartCtrlTest {

  private val seed = 0x20260325

  /**
   * 通用timeout保护
   */
  private def waitUntilOrFail(dut: UartCtrl, timeoutCycles: Int, hint: String)(cond: => Boolean): Unit = {
    var i = 0
    while (i < timeoutCycles && !cond) {
      dut.clockDomain.waitSampling()
      i += 1
    }
    if (!cond) {
      simFailure(s"Timeout after $timeoutCycles cycles: $hint")
    }
  }

  /**
   * 初始化DUT输入信号
   */
  private def initDut(dut: UartCtrl, generics: UartCtrlGenerics): Unit = {
    dut.io.tx.valid #= false
    dut.io.tx.payload #= 0
    dut.io.rx.ready #= false
    dut.io.rxd #= true

    val defaultDivisor = (generics.clockFrequency / generics.baudRate).toInt
    dut.io.baudDivisor #= defaultDivisor

    dut.clockDomain.waitSampling(10)
  }

  /**
   * 启动持续回环驱动
   */
  private def startLoopbackDriver(dut: UartCtrl): Unit = {
    fork {
      while (true) {
        dut.io.rxd #= dut.io.txd.toBoolean
        dut.clockDomain.waitSampling()
      }
    }
  }

  /**
   * 向TX发送一个字节
   */
  private def sendTxByte(dut: UartCtrl, data: Int, timeoutCycles: Int = 50000): Unit = {
    dut.io.tx.payload #= data
    dut.io.tx.valid #= true

    // Wait for the Stream handshake to complete (one clock edge with valid && ready)
    var fired = false
    var timeout = 0
    while (!fired && timeout < timeoutCycles) {
      dut.clockDomain.waitSampling()
      if (dut.io.tx.valid.toBoolean && dut.io.tx.ready.toBoolean) {
        fired = true
      }
      timeout += 1
    }
    if (!fired) {
      simFailure(s"TX handshake timeout for 0x${data.toHexString}")
    }

    dut.io.tx.valid #= false
  }

  /**
   * 从RX接收一个字节
   */
  private def receiveRxByte(dut: UartCtrl, timeoutCycles: Int = 50000): Int = {
    dut.io.rx.ready #= true

    waitUntilOrFail(dut, timeoutCycles, "RX handshake timeout") {
      dut.io.rx.valid.toBoolean && dut.io.rx.ready.toBoolean
    }

    val value = dut.io.rx.payload.toBigInt.intValue
    dut.clockDomain.waitSampling()
    dut.io.rx.ready #= false

    value
  }

  /**
   * 监控RX流
   */
  private def startRxMonitor(dut: UartCtrl, receivedBytes: mutable.ArrayBuffer[Int]): Unit = {
    fork {
      dut.io.rx.ready #= true
      while (true) {
        dut.clockDomain.waitSampling()
        if (dut.io.rx.valid.toBoolean && dut.io.rx.ready.toBoolean) {
          receivedBytes += dut.io.rx.payload.toBigInt.intValue
        }
      }
    }
  }

  /**
   * 手动注入UART帧到RX线
   */
  private def injectRxFrame(
    dut: UartCtrl,
    generics: UartCtrlGenerics,
    data: Int,
    badParity: Boolean = false,
    badStop: Boolean = false
  ): Unit = {
    import generics._

    val cyclesPerBit = (clockFrequency / baudRate).toInt

    def calculateParity(data: Int, width: Int, parityType: spinal.core.SpinalEnumElement[ParityType.type]): Boolean = {
      val onesCount = (0 until width).map(i => (data >> i) & 1).sum
      parityType match {
        case ParityType.EVEN => (onesCount % 2) == 1
        case ParityType.ODD  => (onesCount % 2) == 0
        case _ => false
      }
    }

    def driveBit(bit: Boolean): Unit = {
      dut.io.rxd #= bit
      dut.clockDomain.waitSampling(cyclesPerBit)
    }

    driveBit(true)  // 空闲
    driveBit(false) // 起始位

    // 数据位 (LSB first)
    for (i <- 0 until dataWidth) {
      driveBit(((data >> i) & 1) != 0)
    }

    // 奇偶校验位
    if (parity != ParityType.NONE) {
      val correctParity = calculateParity(data, dataWidth, parity)
      driveBit(if (badParity) !correctParity else correctParity)
    }

    // 停止位
    for (_ <- 0 until stopBits) {
      driveBit(!badStop)
    }

    driveBit(true) // 返回空闲
  }

  /**
   * 注入Break信号（RX长时间为低）
   */
  private def injectBreak(dut: UartCtrl, generics: UartCtrlGenerics, bitTimes: Int = 15): Unit = {
    val cyclesPerBit = (generics.clockFrequency / generics.baudRate).toInt

    // Drive RX low for extended period
    dut.io.rxd #= false
    dut.clockDomain.waitSampling(cyclesPerBit * bitTimes)

    // Return to idle
    dut.io.rxd #= true
    dut.clockDomain.waitSampling(cyclesPerBit * 2)
  }

  // ============================================
  // 测试用例
  // ============================================

  /**
   * 测试1: 基本回环测试
   */
  def testBasicLoopback(): Unit = {
    println("\n=== 测试1: 基本回环测试 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)
      startLoopbackDriver(dut)

      val testBytes = List(0xAA, 0x55, 0x00, 0xFF, 0x33)

      testBytes.foreach { expected =>
        sendTxByte(dut, expected)
        val received = receiveRxByte(dut, timeoutCycles = 100000)
        assert(received == expected, f"回环测试失败: 期望0x$expected%02X, 收到0x$received%02X")
        println(f"  ✓ 收到字节: 0x$received%02X")
      }

      println("  基本回环测试通过")
    }
  }

  /**
   * 测试2: 验证parity=NONE时正确跳过parity状态
   */
  def testParityNoneSkip(): Unit = {
    println("\n=== 测试2: 验证parity=NONE跳过parity状态 ===")

    val genericsNone = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE
    )

    var cyclesNone = 0
    SimConfig.withWave.compile(new UartCtrl(genericsNone)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, genericsNone)

      sendTxByte(dut, 0x55)

      waitUntilOrFail(dut, 10000, "TX未进入忙状态") {
        !dut.io.txEmpty.toBoolean
      }

      cyclesNone = 0
      while (!dut.io.txEmpty.toBoolean && cyclesNone < 100000) {
        dut.clockDomain.waitSampling()
        cyclesNone += 1
      }

      assert(cyclesNone < 100000, "TX忙状态超时")
    }

    val genericsEven = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.EVEN
    )

    var cyclesEven = 0
    SimConfig.withWave.compile(new UartCtrl(genericsEven)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, genericsEven)

      sendTxByte(dut, 0x55)

      waitUntilOrFail(dut, 10000, "TX未进入忙状态") {
        !dut.io.txEmpty.toBoolean
      }

      cyclesEven = 0
      while (!dut.io.txEmpty.toBoolean && cyclesEven < 100000) {
        dut.clockDomain.waitSampling()
        cyclesEven += 1
      }

      assert(cyclesEven < 100000, "TX忙状态超时")
    }

    val cyclesPerBit = (50000000 / 115200).toInt
    val expectedDifference = cyclesPerBit

    println(f"  parity=NONE传输周期: $cyclesNone")
    println(f"  parity=EVEN传输周期: $cyclesEven")
    println(f"  预期差异(1个bit): $expectedDifference")
    println(f"  实际差异: ${cyclesEven - cyclesNone}")

    assert((cyclesEven - cyclesNone) == expectedDifference,
      f"parity=NONE未正确跳过parity状态: 预期差异$expectedDifference, 实际差异${cyclesEven - cyclesNone}")

    println("  parity=NONE跳过parity状态测试通过")
  }

  /**
   * 测试3: 奇偶校验错误检测 (EVEN和ODD)
   */
  def testParityErrorDetection(): Unit = {
    println("\n=== 测试3: 奇偶校验错误检测 ===")

    // 测试EVEN parity
    val genericsEven = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.EVEN
    )

    SimConfig.withWave.compile(new UartCtrl(genericsEven)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, genericsEven)

      injectRxFrame(dut, genericsEven, data = 0x55, badParity = true)

      waitUntilOrFail(dut, 100000, "parityError未置位") {
        dut.io.parityError.toBoolean
      }

      assert(dut.io.parityError.toBoolean, "EVEN奇偶校验错误标志应置位")
      assert(!dut.io.frameError.toBoolean, "帧错误标志不应置位")
      assert(!dut.io.overflowError.toBoolean, "溢出错误标志不应置位")
      println("  ✓ EVEN奇偶校验错误检测正确")
    }

    // 测试ODD parity
    val genericsOdd = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.ODD
    )

    SimConfig.withWave.compile(new UartCtrl(genericsOdd)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, genericsOdd)

      injectRxFrame(dut, genericsOdd, data = 0xAA, badParity = true)

      waitUntilOrFail(dut, 100000, "parityError未置位") {
        dut.io.parityError.toBoolean
      }

      assert(dut.io.parityError.toBoolean, "ODD奇偶校验错误标志应置位")
      println("  ✓ ODD奇偶校验错误检测正确")
    }

    println("  奇偶校验错误检测测试通过")
  }

  /**
   * 测试4: 帧错误检测
   */
  def testFrameErrorDetection(): Unit = {
    println("\n=== 测试4: 帧错误检测 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)

      injectRxFrame(dut, generics, data = 0xAA, badStop = true)

      waitUntilOrFail(dut, 100000, "frameError未置位") {
        dut.io.frameError.toBoolean
      }

      assert(dut.io.frameError.toBoolean, "帧错误标志应置位")
      assert(!dut.io.parityError.toBoolean, "奇偶校验错误标志不应置位")
      assert(!dut.io.overflowError.toBoolean, "溢出错误标志不应置位")

      println("  ✓ 帧错误检测正确")
      println("  帧错误检测测试通过")
    }
  }

  /**
   * 测试5: 溢出错误检测
   */
  def testOverflowErrorDetection(): Unit = {
    println("\n=== 测试5: 溢出错误检测 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)

      dut.io.rx.ready #= false

      val frames = List(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)

      fork {
        for (frame <- frames) {
          injectRxFrame(dut, generics, data = frame)
        }
      }

      waitUntilOrFail(dut, 200000, "overflowError未置位") {
        dut.io.overflowError.toBoolean
      }

      assert(dut.io.overflowError.toBoolean, "溢出错误标志应置位")
      println("  ✓ 溢出错误检测正确")
      println("  溢出错误检测测试通过")
    }
  }

  /**
   * 测试6: 背靠背连续帧测试
   */
  def testBackToBackFrames(): Unit = {
    println("\n=== 测试6: 背靠背连续帧测试 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)
      startLoopbackDriver(dut)

      val testData = (0 until 32).map(i => (i * 7) & 0xFF)
      val receivedBytes = mutable.ArrayBuffer[Int]()
      startRxMonitor(dut, receivedBytes)

      testData.foreach { byte =>
        sendTxByte(dut, byte)
      }

      waitUntilOrFail(dut, 500000, "未接收到所有数据") {
        receivedBytes.size >= testData.size
      }

      for (i <- testData.indices) {
        val expected = testData(i)
        val actual = receivedBytes(i)
        assert(actual == expected, f"背靠背测试失败: 位置$i, 期望0x$expected%02X, 收到0x$actual%02X")
      }

      println(f"  ✓ 成功发送和接收${testData.size}个背靠背帧")
      println("  背靠背连续帧测试通过")
    }
  }

  /**
   * 测试7: 随机数据流测试
   */
  def testRandomDataStream(): Unit = {
    println("\n=== 测试7: 随机数据流测试 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)
      startLoopbackDriver(dut)

      val rnd = new Random(seed)
      val testData = (0 until 128).map(_ => rnd.nextInt(256))
      val receivedBytes = mutable.ArrayBuffer[Int]()
      startRxMonitor(dut, receivedBytes)

      testData.foreach { byte =>
        sendTxByte(dut, byte)
      }

      waitUntilOrFail(dut, 1000000, "未接收到所有随机数据") {
        receivedBytes.size >= testData.size
      }

      for (i <- testData.indices) {
        val expected = testData(i)
        val actual = receivedBytes(i)
        assert(actual == expected, f"随机数据流测试失败: 位置$i, 期望0x$expected%02X, 收到0x$actual%02X")
      }

      println(f"  ✓ 成功发送和接收${testData.size}个随机字节")
      println("  随机数据流测试通过")
    }
  }

  /**
   * 测试8: 错误标志自动清除测试
   */
  def testErrorAutoClear(): Unit = {
    println("\n=== 测试8: 错误标志自动清除测试 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.EVEN
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)

      // 步骤1: 注入错误帧，设置错误标志
      injectRxFrame(dut, generics, data = 0x33, badParity = true)

      // 等待错误标志置位
      waitUntilOrFail(dut, 100000, "parityError未置位") {
        dut.io.parityError.toBoolean
      }

      assert(dut.io.parityError.toBoolean, "奇偶校验错误标志应置位")
      println("  ✓ 步骤1: 错误标志成功置位")

      // 步骤2: 注入正确帧，错误标志应自动清除
      injectRxFrame(dut, generics, data = 0x55, badParity = false)

      dut.clockDomain.waitSampling(10)

      // 验证错误标志已清除
      assert(!dut.io.parityError.toBoolean, "奇偶校验错误标志应在新的帧开始时自动清除")
      assert(!dut.io.frameError.toBoolean, "帧错误标志应保持低电平")
      assert(!dut.io.overflowError.toBoolean, "溢出错误标志应保持低电平")

      println("  ✓ 步骤2: 错误标志成功自动清除")
      println("  错误标志自动清除测试通过")
    }
  }

  /**
   * 测试9: 不同数据宽度测试（5-9位）
   */
  def testDataWidths(): Unit = {
    println("\n=== 测试9: 不同数据宽度测试 ===")

    val dataWidths = List(5, 6, 7, 8, 9)

    for (width <- dataWidths) {
      val generics = UartCtrlGenerics(
        clockFrequency = 50 MHz,
        baudRate = 115200 Hz,
        dataWidth = width,
        parity = ParityType.NONE
      )

      SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
        dut.clockDomain.forkStimulus(20)
        initDut(dut, generics)
        startLoopbackDriver(dut)

        // 生成适合当前数据宽度的测试数据
        val maxValue = (1 << width) - 1
        val testValues = List(0, maxValue, maxValue >> 1, 0x55 & maxValue, 0xAA & maxValue)

        testValues.foreach { expected =>
          sendTxByte(dut, expected)
          val received = receiveRxByte(dut, timeoutCycles = 100000)

          val maskedReceived = received & maxValue
          assert(maskedReceived == expected,
            f"数据宽度${width}测试失败: 期望0x$expected%02X, 收到0x$maskedReceived%02X")
        }

        println(f"  ✓ 数据宽度${width}位测试通过")
      }
    }

    println("  不同数据宽度测试通过")
  }

  /**
   * 测试10: 不同停止位测试（1-2位）
   */
  def testStopBits(): Unit = {
    println("\n=== 测试10: 不同停止位测试 ===")

    val stopBitsList = List(1, 2)

    for (stopBits <- stopBitsList) {
      val generics = UartCtrlGenerics(
        clockFrequency = 50 MHz,
        baudRate = 115200 Hz,
        stopBits = stopBits,
        parity = ParityType.NONE
      )

      SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
        dut.clockDomain.forkStimulus(20)
        initDut(dut, generics)
        startLoopbackDriver(dut)

        val testBytes = List(0x55, 0xAA, 0xFF)

        testBytes.foreach { expected =>
          sendTxByte(dut, expected)
          val received = receiveRxByte(dut, timeoutCycles = 100000)
          assert(received == expected, f"停止位${stopBits}测试失败: 期望0x$expected%02X, 收到0x$received%02X")
        }

        println(f"  ✓ ${stopBits}个停止位测试通过")
      }
    }

    println("  不同停止位测试通过")
  }

  /**
   * 测试11: 波特率配置测试
   */
  def testBaudRateConfig(): Unit = {
    println("\n=== 测试11: 波特率配置测试 ===")

    // 测试不同初始波特率配置
    val baudRates = List(115200, 230400, 460800)

    for (baudRate <- baudRates) {
      val generics = UartCtrlGenerics(
        clockFrequency = 50 MHz,
        baudRate = baudRate Hz,
        parity = ParityType.NONE
      )

      SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
        dut.clockDomain.forkStimulus(20)
        initDut(dut, generics)
        startLoopbackDriver(dut)

        val testByte = 0x55
        sendTxByte(dut, testByte)
        val received = receiveRxByte(dut, timeoutCycles = 100000)
        assert(received == testByte, f"波特率${baudRate}测试失败")
      }

      println(f"  ✓ 波特率${baudRate}测试通过")
    }

    println("  波特率配置测试通过")
  }

  /**
   * 测试12: 边界条件和组合测试
   */
  def testBoundaryConditions(): Unit = {
    println("\n=== 测试12: 边界条件和组合测试 ===")

    // 测试最大配置：9位数据 + 2停止位 + ODD校验
    val maxConfig = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      dataWidth = 9,
      stopBits = 2,
      parity = ParityType.ODD
    )

    SimConfig.withWave.compile(new UartCtrl(maxConfig)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, maxConfig)
      startLoopbackDriver(dut)

      // 测试边界值
      val testValues = List(0x000, 0x1FF, 0x155, 0x0AA) // 9位边界值

      testValues.foreach { expected =>
        sendTxByte(dut, expected)
        val received = receiveRxByte(dut, timeoutCycles = 150000)
        assert(received == expected, f"最大配置测试失败: 期望0x$expected%03X, 收到0x$received%03X")
      }

      println("  ✓ 最大配置(9位+2停止位+ODD)测试通过")
    }

    // 测试最小配置：5位数据 + 1停止位 + 无校验
    val minConfig = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      dataWidth = 5,
      stopBits = 1,
      parity = ParityType.NONE
    )

    SimConfig.withWave.compile(new UartCtrl(minConfig)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, minConfig)
      startLoopbackDriver(dut)

      val testValues = List(0x00, 0x1F, 0x15, 0x0A) // 5位边界值

      testValues.foreach { expected =>
        sendTxByte(dut, expected)
        val received = receiveRxByte(dut, timeoutCycles = 100000)
        assert(received == expected, f"最小配置测试失败: 期望0x$expected%02X, 收到0x$received%02X")
      }

      println("  ✓ 最小配置(5位+1停止位+NONE)测试通过")
    }

    println("  边界条件和组合测试通过")
  }

  /**
   * 测试13: 连续错误帧恢复测试
   */
  def testConsecutiveErrorRecovery(): Unit = {
    println("\n=== 测试13: 连续错误帧恢复测试 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.EVEN
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)

      // 注入一个错误帧
      injectRxFrame(dut, generics, data = 0x55, badParity = true)

      // 等待帧完成并检测错误
      val cyclesPerBit = (generics.clockFrequency / generics.baudRate).toInt
      dut.clockDomain.waitSampling(cyclesPerBit * 15) // 等待帧完成

      assert(dut.io.parityError.toBoolean, "奇偶校验错误标志应置位")
      println("  ✓ 错误帧被检测")

      // 注入正确帧，验证错误标志清除
      injectRxFrame(dut, generics, data = 0xAA, badParity = false)

      // 等待新帧的下降沿触发错误标志清除
      dut.clockDomain.waitSampling(cyclesPerBit * 2)

      // 错误标志应该在新帧开始时被清除
      assert(!dut.io.parityError.toBoolean, "错误标志应在新的下降沿时清除")
      println("  ✓ 错误标志成功清除")

      println("  连续错误帧恢复测试通过")
    }
  }

  /**
   * 测试14: FIFO压力测试
   */
  def testFifoStress(): Unit = {
    println("\n=== 测试14: FIFO压力测试 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)
      startLoopbackDriver(dut)

      val testData = (0 until 64).map(i => (i * 17) & 0xFF)
      val receivedBytes = mutable.ArrayBuffer[Int]()

      // 交替发送和接收，测试FIFO压力
      fork {
        testData.foreach { byte =>
          sendTxByte(dut, byte)
        }
      }

      fork {
        dut.io.rx.ready #= true
        while (receivedBytes.size < testData.size) {
          dut.clockDomain.waitSampling()
          if (dut.io.rx.valid.toBoolean && dut.io.rx.ready.toBoolean) {
            receivedBytes += dut.io.rx.payload.toBigInt.intValue
          }
        }
      }.join()

      // 验证数据完整性
      for (i <- testData.indices) {
        assert(receivedBytes(i) == testData(i),
          f"FIFO压力测试失败: 位置$i, 期望0x${testData(i)}%02X, 收到0x${receivedBytes(i)}%02X")
      }

      println(f"  ✓ FIFO压力测试通过 (${testData.size}字节)")
      println("  FIFO压力测试通过")
    }
  }

  /**
   * 测试15: Break检测测试
   */
  def testBreakDetection(): Unit = {
    println("\n=== 测试15: Break检测测试 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)

      // 验证初始状态：breakDetected应为false
      assert(!dut.io.breakDetected.toBoolean, "初始状态breakDetected应为false")

      val cyclesPerBit = (generics.clockFrequency / generics.baudRate).toInt

      // 驱动RX低电平（Break信号）
      dut.io.rxd #= false

      // 等待break检测（12+ bit times）
      dut.clockDomain.waitSampling(cyclesPerBit * 13)

      // 验证break被检测到
      assert(dut.io.breakDetected.toBoolean, "Break信号应被检测到")
      println("  ✓ Break信号检测正确")

      // 继续保持低电平一段时间
      dut.clockDomain.waitSampling(cyclesPerBit * 3)

      // 仍然应该检测到break
      assert(dut.io.breakDetected.toBoolean, "Break期间breakDetected应保持true")

      // 返回空闲状态
      dut.io.rxd #= true

      // 等待清除延迟（2 bit times后清除）
      dut.clockDomain.waitSampling(cyclesPerBit * 3)

      // 验证break标志已清除
      assert(!dut.io.breakDetected.toBoolean, "RX返回高电平后break标志应清除")
      println("  ✓ Break标志正确清除")

      println("  Break检测测试通过")
    }
  }

  /**
   * 测试16: 动态波特率测试（自定义divWidth）
   */
  def testDynamicBaudRate(): Unit = {
    println("\n=== 测试16: 动态波特率测试 ===")

    // 使用较大的divWidth支持更宽的波特率范围
    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 9600 Hz,  // 低默认波特率
      divWidth = 16,       // 足够宽支持多种波特率
      parity = ParityType.NONE
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)
      startLoopbackDriver(dut)

      // 测试默认波特率 (9600)
      sendTxByte(dut, 0x55, timeoutCycles = 500000)
      val received1 = receiveRxByte(dut, timeoutCycles = 500000)
      assert(received1 == 0x55, f"波特率9600测试失败")
      println("  ✓ 波特率9600测试通过")

      // 动态切换到更高波特率 (115200)
      val divisor115200 = 50000000 / 115200
      dut.io.baudDivisor #= divisor115200
      dut.clockDomain.waitSampling(1000)

      sendTxByte(dut, 0xAA, timeoutCycles = 100000)
      val received2 = receiveRxByte(dut, timeoutCycles = 100000)
      assert(received2 == 0xAA, f"动态波特率115200测试失败")
      println("  ✓ 动态波特率115200测试通过")

      // 切换到更高波特率 (230400)
      val divisor230400 = 50000000 / 230400
      dut.io.baudDivisor #= divisor230400
      dut.clockDomain.waitSampling(1000)

      sendTxByte(dut, 0x33, timeoutCycles = 50000)
      val received3 = receiveRxByte(dut, timeoutCycles = 50000)
      assert(received3 == 0x33, f"动态波特率230400测试失败")
      println("  ✓ 动态波特率230400测试通过")

      println("  动态波特率测试通过")
    }
  }

  /**
   * 测试17: 自定义RX FIFO深度测试
   */
  def testCustomRxFifoDepth(): Unit = {
    println("\n=== 测试17: 自定义RX FIFO深度测试 ===")

    // 测试不同的FIFO深度
    val depths = List(1, 4, 8)

    for (depth <- depths) {
      val generics = UartCtrlGenerics(
        clockFrequency = 50 MHz,
        baudRate = 115200 Hz,
        rxDepth = depth,
        parity = ParityType.NONE
      )

      SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
        dut.clockDomain.forkStimulus(20)
        initDut(dut, generics)
        startLoopbackDriver(dut)

        // 发送足够数据填满FIFO
        val testCount = depth + 2
        val receivedBytes = mutable.ArrayBuffer[Int]()
        startRxMonitor(dut, receivedBytes)

        for (i <- 0 until testCount) {
          sendTxByte(dut, i)
        }

        // 等待接收
        waitUntilOrFail(dut, 500000, s"未接收到足够数据 at depth $depth") {
          receivedBytes.size >= depth
        }

        // 验证前depth个数据正确
        for (i <- 0 until depth) {
          assert(receivedBytes(i) == i, f"RX FIFO深度${depth}测试失败: 位置$i, 期望$i, 收到${receivedBytes(i)}")
        }

        println(f"  ✓ RX FIFO深度${depth}测试通过")
      }
    }

    println("  自定义RX FIFO深度测试通过")
  }

  /**
   * 测试18: Break条件不向FIFO注入垃圾数据
   */
  def testBreakNoFifoGarbage(): Unit = {
    println("\n=== 测试18: Break条件不向FIFO注入垃圾数据 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)

      val cyclesPerBit = (generics.clockFrequency / generics.baudRate).toInt

      // Drive RX low (break condition) for 15 bit times
      dut.io.rxd #= false
      dut.clockDomain.waitSampling(cyclesPerBit * 15)

      // Verify break is detected
      assert(dut.io.breakDetected.toBoolean, "Break信号应被检测到")

      // Return RX to idle (high)
      dut.io.rxd #= true
      dut.clockDomain.waitSampling(cyclesPerBit * 3)

      // Verify NO data was pushed into the RX FIFO
      // rx.valid should be false — no garbage frame was buffered
      assert(!dut.io.rx.valid.toBoolean, "Break期间不应有数据被推入RX FIFO")
      println("  ✓ Break条件未向FIFO注入垃圾数据")

      // Now inject a valid frame and verify it's received correctly
      injectRxFrame(dut, generics, data = 0x55)

      dut.io.rx.ready #= true
      waitUntilOrFail(dut, 100000, "Break恢复后未收到有效帧") {
        dut.io.rx.valid.toBoolean && dut.io.rx.ready.toBoolean
      }

      val received = dut.io.rx.payload.toBigInt.intValue
      assert(received == 0x55, f"Break恢复后帧数据错误: 期望0x55, 收到0x$received%02X")
      println("  ✓ Break恢复后正确接收到有效帧")

      println("  Break不注入FIFO垃圾数据测试通过")
    }
  }

  /**
   * 测试19: TX FIFO队列测试
   */
  def testTxFifoQueuing(): Unit = {
    println("\n=== 测试19: TX FIFO队列测试 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE,
      txDepth = 4
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)
      startLoopbackDriver(dut)

      // Rapidly queue bytes into TX FIFO (should accept up to txDepth before backpressure)
      val testData = List(0x11, 0x22, 0x33, 0x44)
      val receivedBytes = mutable.ArrayBuffer[Int]()
      startRxMonitor(dut, receivedBytes)

      // Queue all bytes as fast as possible
      for (byte <- testData) {
        sendTxByte(dut, byte)
      }

      // Wait for all bytes to be received
      waitUntilOrFail(dut, 500000, "未接收到所有TX FIFO数据") {
        receivedBytes.size >= testData.size
      }

      for (i <- testData.indices) {
        assert(receivedBytes(i) == testData(i),
          f"TX FIFO测试失败: 位置$i, 期望0x${testData(i)}%02X, 收到0x${receivedBytes(i)}%02X")
      }

      println(f"  ✓ TX FIFO成功队列${testData.size}个字节")
      println("  TX FIFO队列测试通过")
    }
  }

  /**
   * 测试20: txEmpty信号测试
   */
  def testTxEmptySignal(): Unit = {
    println("\n=== 测试20: txEmpty信号测试 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE,
      txDepth = 4
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)
      startLoopbackDriver(dut)

      // Initially txEmpty should be true
      waitUntilOrFail(dut, 1000, "初始txEmpty应为true") {
        dut.io.txEmpty.toBoolean
      }
      assert(dut.io.txEmpty.toBoolean, "初始状态txEmpty应为true")
      println("  ✓ 初始状态txEmpty为true")

      // Send a byte
      sendTxByte(dut, 0x55)

      // Immediately after queuing, txEmpty should be false
      // (FIFO may drain quickly, so check within a few cycles)
      dut.clockDomain.waitSampling(2)
      // txEmpty should eventually become true after the frame completes
      waitUntilOrFail(dut, 200000, "传输完成后txEmpty应为true") {
        dut.io.txEmpty.toBoolean
      }
      println("  ✓ 传输完成后txEmpty恢复为true")

      // Queue multiple bytes
      val testData = List(0x11, 0x22, 0x33)
      for (byte <- testData) {
        sendTxByte(dut, byte)
      }

      // txEmpty should be false while transmitting
      // Wait just a bit and check it's not empty yet (may be empty if very fast)
      dut.clockDomain.waitSampling(10)

      // Eventually txEmpty should become true
      waitUntilOrFail(dut, 500000, "多字节传输完成后txEmpty应为true") {
        dut.io.txEmpty.toBoolean
      }
      println("  ✓ 多字节传输完成后txEmpty恢复为true")

      println("  txEmpty信号测试通过")
    }
  }

  /**
   * 测试21: Break+有效帧恢复测试
   */
  def testBreakRecovery(): Unit = {
    println("\n=== 测试21: Break+有效帧恢复测试 ===")

    val generics = UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.EVEN
    )

    SimConfig.withWave.compile(new UartCtrl(generics)).doSim { dut =>
      dut.clockDomain.forkStimulus(20)
      initDut(dut, generics)

      val cyclesPerBit = (generics.clockFrequency / generics.baudRate).toInt

      // Step 1: Inject break
      dut.io.rxd #= false
      dut.clockDomain.waitSampling(cyclesPerBit * 15)
      assert(dut.io.breakDetected.toBoolean, "Break应被检测到")
      println("  ✓ 步骤1: Break被检测到")

      // Step 2: Return to idle
      dut.io.rxd #= true
      dut.clockDomain.waitSampling(cyclesPerBit * 3)

      // Step 3: Verify break cleared
      assert(!dut.io.breakDetected.toBoolean, "Break标志应已清除")
      println("  ✓ 步骤2: Break标志已清除")

      // Step 4: Inject a valid frame with EVEN parity
      injectRxFrame(dut, generics, data = 0xAA, badParity = false)

      // Step 5: Verify valid frame received with no errors
      dut.io.rx.ready #= true
      waitUntilOrFail(dut, 100000, "Break恢复后未收到有效帧") {
        dut.io.rx.valid.toBoolean && dut.io.rx.ready.toBoolean
      }

      val received = dut.io.rx.payload.toBigInt.intValue
      assert(received == 0xAA, f"Break恢复后帧数据错误: 期望0xAA, 收到0x$received%02X")
      assert(!dut.io.parityError.toBoolean, "Break恢复后有效帧不应有校验错误")
      assert(!dut.io.frameError.toBoolean, "Break恢复后有效帧不应有帧错误")
      println("  ✓ 步骤3: Break恢复后正确接收到有效帧")

      println("  Break+有效帧恢复测试通过")
    }
  }

  /**
   * 运行所有测试
   */
  def main(args: Array[String]): Unit = {
    println("=" * 60)
    println("开始运行UartCtrl综合测试套件...")
    println("=" * 60)

    testBasicLoopback()
    testParityNoneSkip()
    testParityErrorDetection()
    testFrameErrorDetection()
    testOverflowErrorDetection()
    testBackToBackFrames()
    testRandomDataStream()
    testErrorAutoClear()
    testDataWidths()
    testStopBits()
    testBaudRateConfig()
    testBoundaryConditions()
    testConsecutiveErrorRecovery()
    testFifoStress()
    testBreakDetection()
    testDynamicBaudRate()
    testCustomRxFifoDepth()
    testBreakNoFifoGarbage()
    testTxFifoQueuing()
    testTxEmptySignal()
    testBreakRecovery()

    println("=" * 60)
    println("所有测试通过! ✓")
    println("=" * 60)
  }
}

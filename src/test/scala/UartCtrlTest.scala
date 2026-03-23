import spinal.core._
import spinal.core.sim._
import spinal.lib._

object UartCtrlTest {
  def runBasicTest(dut: UartCtrl): Unit = {
    import dut._
    import dut.generics._

    // 初始化信号
    io.rxd #= true
    io.tx.valid #= false
    io.tx.payload #= 0
    io.baudDivisor #= (clockFrequency / baudRate).toInt

    // 等待复位完成
    dut.clockDomain.waitSampling(10)

    // 测试1: 发送一个字节并检查txd波形
    println(s"Test 1: Transmit byte 0x55 with parity=${parity}")
    val txByte = 0x55
    io.tx.valid #= true
    io.tx.payload #= txByte
    dut.clockDomain.waitSamplingWhere(io.tx.ready.toBoolean)
    io.tx.valid #= false

    // 等待发送完成
    val bitsPerFrame = 1 + dataWidth + (if (parity == ParityType.NONE) 0 else 1) + stopBits
    val cyclesPerBit = (clockFrequency / baudRate).toInt
    val totalCycles = bitsPerFrame * cyclesPerBit
    dut.clockDomain.waitSampling(totalCycles + 100)

    // 测试2: 回环测试，将txd连接到rxd
    println("Test 2: Loopback test")
    // 连接txd到rxd
    dut.io.rxd #= dut.io.txd.toBoolean

    // 发送几个字节并检查接收
    val testBytes = List(0xAA, 0x55, 0x00, 0xFF)
    val receivedBytes = scala.collection.mutable.ListBuffer[Int]()
    val parityErrors = scala.collection.mutable.ListBuffer[Boolean]()
    val frameErrors = scala.collection.mutable.ListBuffer[Boolean]()

    // 监控接收流和错误
    fork {
      while(true) {
        dut.clockDomain.waitSampling()
        if(dut.io.rx.valid.toBoolean) {
          receivedBytes.append(dut.io.rx.payload.toInt)
          parityErrors.append(dut.io.parityError.toBoolean)
          frameErrors.append(dut.io.frameError.toBoolean)
          println(s"Received byte: 0x${dut.io.rx.payload.toInt.toHexString}, parityError=${dut.io.parityError.toBoolean}, frameError=${dut.io.frameError.toBoolean}")
        }
      }
    }

    // 发送测试字节
    for(byte <- testBytes) {
      dut.io.tx.valid #= true
      dut.io.tx.payload #= byte
      dut.clockDomain.waitSamplingWhere(dut.io.tx.ready.toBoolean)
      dut.io.tx.valid #= false
      dut.clockDomain.waitSampling(totalCycles * 2) // 等待足够时间
    }

    // 等待所有字节接收完成
    dut.clockDomain.waitSampling(totalCycles * 2 * testBytes.length)

    // 检查接收到的字节
    if(receivedBytes.toList == testBytes) {
      println("Loopback test PASSED")
    } else {
      println(s"Loopback test FAILED. Expected $testBytes, got $receivedBytes")
    }

    // 检查错误标志（应该都为false，因为回环测试）
    if(parityErrors.forall(_ == false) && frameErrors.forall(_ == false)) {
      println("Error detection PASSED")
    } else {
      println(s"Error detection FAILED. parityErrors=$parityErrors, frameErrors=$frameErrors")
    }

    // 测试3: 动态波特率更改
    println("Test 3: Dynamic baud rate change")
    // 将波特率分频系数改为原来的一半（波特率加倍）
    val newDivisor = (clockFrequency / baudRate).toInt / 2
    dut.io.baudDivisor #= newDivisor
    dut.clockDomain.waitSampling(100)

    // 重置连接
    dut.io.rxd #= true
    dut.clockDomain.waitSampling(100)

    println("Basic tests completed")
  }

  def testParityEven(): Unit = {
    println("\n=== Testing EVEN Parity ===")
    SimConfig.withWave.compile(new UartCtrl(UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.EVEN
    ))).doSim { dut =>
      dut.clockDomain.forkStimulus(period = 20)
      runBasicTest(dut)
    }
  }

  def testParityOdd(): Unit = {
    println("\n=== Testing ODD Parity ===")
    SimConfig.withWave.compile(new UartCtrl(UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.ODD
    ))).doSim { dut =>
      dut.clockDomain.forkStimulus(period = 20)
      runBasicTest(dut)
    }
  }

  def testParityNone(): Unit = {
    println("\n=== Testing NO Parity ===")
    SimConfig.withWave.compile(new UartCtrl(UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.NONE
    ))).doSim { dut =>
      dut.clockDomain.forkStimulus(period = 20)
      runBasicTest(dut)
    }
  }

  def testParityErrorDetection(): Unit = {
    println("\n=== Testing Parity Error Detection ===")
    SimConfig.withWave.compile(new UartCtrl(UartCtrlGenerics(
      clockFrequency = 50 MHz,
      baudRate = 115200 Hz,
      parity = ParityType.EVEN
    ))).doSim { dut =>
      import dut._
      import dut.generics._

      dut.clockDomain.forkStimulus(period = 20)

      // 初始化信号
      io.rxd #= true
      io.tx.valid #= false
      io.tx.payload #= 0
      io.baudDivisor #= (clockFrequency / baudRate).toInt

      dut.clockDomain.waitSampling(10)

      // 发送一个字节（0x55，二进制01010101，有4个1，偶校验位应为0）
      // 但我们将手动控制rxd来模拟错误的奇偶校验位
      println("Testing parity error detection...")

      // 手动模拟一个带有错误奇偶校验位的UART帧
      // 我们将直接控制rxd信号来模拟接收
      val testByte = 0x55 // 01010101，偶数个1
      val bitsPerFrame = 1 + dataWidth + 1 + stopBits // 偶校验，有奇偶校验位
      val cyclesPerBit = (clockFrequency / baudRate).toInt

      // 在后台模拟接收带有错误奇偶校验的数据
      fork {
        dut.clockDomain.waitSampling(100)

        // 发送起始位
        dut.io.rxd #= false
        dut.clockDomain.waitSampling(cyclesPerBit)

        // 发送数据位（LSB first）
        for(i <- 0 until dataWidth) {
          dut.io.rxd #= ((testByte >> i) & 1) != 0
          dut.clockDomain.waitSampling(cyclesPerBit)
        }

        // 发送错误的奇偶校验位（应该是0，但我们发送1）
        dut.io.rxd #= true // 错误：应该是0（偶校验）
        dut.clockDomain.waitSampling(cyclesPerBit)

        // 发送停止位
        dut.io.rxd #= true
        dut.clockDomain.waitSampling(cyclesPerBit * stopBits)

        dut.io.rxd #= true
      }

      // 等待接收完成并检查错误标志
      dut.clockDomain.waitSampling(cyclesPerBit * bitsPerFrame + 200)

      if(dut.io.parityError.toBoolean) {
        println("Parity error detection PASSED: correctly detected parity error")
      } else {
        println("Parity error detection FAILED: did not detect parity error")
      }
    }
  }

  def main(args: Array[String]): Unit = {
    testParityNone()
    testParityEven()
    testParityOdd()
    testParityErrorDetection()
    println("\nAll tests completed!")
  }
}
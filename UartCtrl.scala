import spinal.core._
import spinal.lib._

case class UartCtrlGenerics(
    clockFrequency : HertzNumber = 50 MHz,
    baudRate       : HertzNumber = 115200 Hz,
    dataWidth      : Int = 8,
    stopBits       : Int = 1,
    parity         : ParityType = ParityType.NONE
)

object ParityType extends SpinalEnum {
  val NONE, EVEN, ODD = newElement()
}

class UartCtrl(generics: UartCtrlGenerics) extends Component {
  import generics._

  val io = new Bundle {
    val txd = out Bool()
    val rxd = in Bool()

    // 发送接口
    val tx = slave(Stream(Bits(dataWidth bits)))
    // 接收接口
    val rx = master(Stream(Bits(dataWidth bits)))

    // 动态波特率分频系数
    val baudDivisor = in UInt(log2Up((clockFrequency / baudRate).toInt + 1) bits) default (U((clockFrequency / baudRate).toInt, log2Up((clockFrequency / baudRate).toInt + 1) bits))

    // 错误指示
    val parityError = out Bool()      // 奇偶校验错误
    val frameError = out Bool()       // 帧错误（停止位错误）
    val overflowError = out Bool()    // 溢出错误（接收FIFO满）
  }

  // 波特率生成器：产生波特率时钟使能信号
  val baudCounter = Reg(UInt(log2Up((clockFrequency / baudRate).toInt + 1) bits)) init(U((clockFrequency / baudRate).toInt))
  val baudTick = baudCounter === 0
  baudCounter := baudCounter - 1
  when(baudTick) {
    baudCounter := io.baudDivisor
  }

  // 发送器逻辑
  val tx = new Area {
    // 状态枚举
    val state = Reg(UInt(3 bits)) init(0)
    val shifter = Reg(Bits(dataWidth bits))
    val parityBit = Reg(Bool()) init(False)
    val txdReg = Reg(Bool()) init(True)
    val bitCounter = Reg(UInt(log2Up(dataWidth + 2) bits)) init(0)

    io.txd := txdReg
    io.tx.ready := False

    when(baudTick) {
      switch(state) {
        // 空闲状态
        is(0) {
          when(io.tx.valid) {
            shifter := io.tx.payload
            // 计算奇偶校验位并存储
            parityBit := parity match {
              case ParityType.EVEN => io.tx.payload.xorR
              case ParityType.ODD  => !io.tx.payload.xorR
              case _ => False
            }
            io.tx.ready := True
            state := 1
            txdReg := False // 起始位
            bitCounter := 0
          }
        }
        // 发送数据位
        is(1) {
          txdReg := shifter(0)
          shifter := shifter >> 1
          bitCounter := bitCounter + 1
          when(bitCounter === dataWidth - 1) {
            state := 2
            bitCounter := 0
          }
        }
        // 奇偶校验位
        is(2) {
          when(parity === ParityType.NONE) {
            state := 3
          } otherwise {
            txdReg := parityBit
            state := 3
          }
        }
        // 停止位
        is(3) {
          txdReg := True
          bitCounter := bitCounter + 1
          when(bitCounter === stopBits - 1) {
            state := 0
          }
        }
      }
    }
  }

  // 接收器逻辑
  val rx = new Area {
    val state = Reg(UInt(2 bits)) init(0)
    val shifter = Reg(Bits(dataWidth bits))
    val parityBit = Reg(Bool())
    val bitCounter = Reg(UInt(log2Up(dataWidth + 2) bits)) init(0)
    val rxdSync = RegNext(RegNext(io.rxd)) // 双重同步
    val sampler = Reg(Bool()) init(True)
    val stopBitError = Reg(Bool()) init(False)
    val rxValidReg = Reg(Bool()) init(False)

    io.rx.valid := rxValidReg
    io.rx.payload := shifter

    sampler := rxdSync

    // 波特率计数器中间点：为了在每位中间采样，我们等待半个波特周期
    val sampleTick = Reg(Bool()) init(False)
    val halfBaudCounter = Reg(UInt(log2Up((clockFrequency / baudRate).toInt + 1) bits)) init(0)
    val halfBaudDivisor = (io.baudDivisor >> 1).resized

    when(state =/= 0) {
      halfBaudCounter := halfBaudCounter - 1
      sampleTick := halfBaudCounter === 0
      when(sampleTick) {
        halfBaudCounter := halfBaudDivisor
      }
    } otherwise {
      halfBaudCounter := halfBaudDivisor
      sampleTick := False
    }

    // 错误指示寄存器
    val parityErrorReg = Reg(Bool()) init(False)
    val frameErrorReg = Reg(Bool()) init(False)

    io.parityError := parityErrorReg
    io.frameError := frameErrorReg
    io.overflowError := False // 简单实现，无FIFO，所以总是为False

    when(baudTick || sampleTick) {
      rxValidReg := False

      switch(state) {
        // 等待起始位
        is(0) {
          // 清除错误标志（新帧开始）
          parityErrorReg := False
          frameErrorReg := False

          when(!sampler) { // 检测到起始位
            state := 1
            bitCounter := 0
            halfBaudCounter := halfBaudDivisor
            stopBitError := False
          }
        }
        // 接收数据位
        is(1) {
          when(sampleTick) { // 在每位中间采样
            shifter(bitCounter) := sampler
            bitCounter := bitCounter + 1
            when(bitCounter === dataWidth - 1) {
              state := 2
              bitCounter := 0
            }
          }
        }
        // 奇偶校验位
        is(2) {
          when(sampleTick) {
            when(parity === ParityType.NONE) {
              state := 3
            } otherwise {
              parityBit := sampler
              state := 3
            }
          }
        }
        // 停止位
        is(3) {
          when(sampleTick) {
            bitCounter := bitCounter + 1
            // 检查停止位（应该为高电平）
            when(sampler === False) {
              stopBitError := True
            }
            when(bitCounter === stopBits - 1) {
              state := 0
              rxValidReg := True
              // 设置错误标志
              parityErrorReg := parityError
              frameErrorReg := stopBitError
            }
          }
        }
      }
    }

    // 奇偶校验错误检测
    val parityError = parity match {
      case ParityType.EVEN => parityBit !== shifter.xorR
      case ParityType.ODD  => parityBit === shifter.xorR
      case _ => False
    }
  }
}

object UartCtrl {
  def main(args: Array[String]): Unit = {
    val config = SpinalConfig(targetDirectory = "rtl")
    config.generateVerilog(new UartCtrl(UartCtrlGenerics()))
  }
}
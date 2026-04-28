import spinal.core._
import spinal.lib._

case class UartCtrlGenerics(
    clockFrequency: HertzNumber = 50 MHz,
    baudRate: HertzNumber = 115200 Hz,
    dataWidth: Int = 8,
    stopBits: Int = 1,
    parity: spinal.core.SpinalEnumElement[ParityType.type] = ParityType.NONE,
    rxDepth: Int = 4,
    txDepth: Int = 4,
    divWidth: Int = -1  // -1 means auto-calculate based on default baudRate
)

object ParityType extends SpinalEnum {
  val NONE, EVEN, ODD = newElement()
}

/** Shared baud generator.
  * tick     : full-bit cadence
  * halfTick : half-bit cadence (can be phase-aligned by alignHalf pulse)
  */
class BaudGen(divWidth: Int, defaultDivisor: Int) extends Component {
  val io = new Bundle {
    val divisor = in UInt (divWidth bits)
    val alignHalf = in Bool ()
    val tick = out Bool ()
    val halfTick = out Bool ()
  }

  // Keep divisor >= 2 so full/half tick generators remain meaningful.
  val safeDivisor = io.divisor.max(U(2, divWidth bits))
  val halfDivisor = (safeDivisor >> 1).resize(divWidth)
  val halfReload = (halfDivisor - U(1, divWidth bits)).resized

  val tickCounter = Reg(UInt(divWidth bits)) init (U(defaultDivisor - 1, divWidth bits))
  io.tick := tickCounter === 0
  tickCounter := tickCounter - 1
  when(io.tick) {
    tickCounter := safeDivisor - 1
  }

  val halfCounter = Reg(UInt(divWidth bits)) init (U(defaultDivisor / 2 - 1, divWidth bits))
  io.halfTick := halfCounter === 0
  halfCounter := halfCounter - 1
  when(io.halfTick) {
    halfCounter := halfReload
  }
  when(io.alignHalf) {
    halfCounter := halfReload
  }
}

class UartCtrl(val generics: UartCtrlGenerics) extends Component {
  import generics._

  require(dataWidth >= 5 && dataWidth <= 9, s"dataWidth must be in [5, 9], got $dataWidth")
  require(stopBits >= 1 && stopBits <= 2, s"stopBits must be in [1, 2], got $stopBits")
  require(rxDepth >= 1, s"rxDepth must be >= 1, got $rxDepth")
  require(txDepth >= 1, s"txDepth must be >= 1, got $txDepth")

  private val defaultDivisor = (clockFrequency / baudRate).toInt
  require(defaultDivisor > 1, s"clockFrequency/baudRate must be > 1, got $defaultDivisor")

  // Allow custom divWidth for wider baud rate range support
  private val effectiveDivWidth = if (divWidth > 0) divWidth else log2Up(defaultDivisor + 1)
  private val hasParity = parity != ParityType.NONE
  private val isEvenParity = parity == ParityType.EVEN
  private val isOddParity = parity == ParityType.ODD
  private val maxFrameBits = 1 + dataWidth + 1 + stopBits // start + data + parity(max1) + stop

  // Break detection threshold: 12+ bit times worth of clock cycles
  private val breakThreshold = defaultDivisor * 12

  val io = new Bundle {
    val txd = out Bool()
    val rxd = in Bool()

    val tx = slave(Stream(Bits(dataWidth bits)))
    val rx = master(Stream(Bits(dataWidth bits)))

    val baudDivisor = in UInt(effectiveDivWidth bits)

    val parityError = out Bool()
    val frameError = out Bool()
    val overflowError = out Bool()
    val breakDetected = out Bool()
    val txEmpty = out Bool()
  }

  val baudGen = new BaudGen(effectiveDivWidth, defaultDivisor)
  baudGen.io.divisor := io.baudDivisor
  baudGen.io.alignHalf := False

  object TxState extends SpinalEnum {
    val IDLE, SHIFT = newElement()
  }
  object RxStartState extends SpinalEnum {
    val IDLE, CONFIRM = newElement()
  }
  object RxSampleState extends SpinalEnum {
    val IDLE, DATA, PARITY, STOP = newElement()
  }

  // ----------------------------
  // TX: FrameBuilder -> Serializer with TX FIFO
  // ----------------------------
  val txStateView = Reg(TxState()) init (TxState.IDLE)
  val txBusy = Reg(Bool()) init (False)
  val txShifter = Reg(Bits(maxFrameBits bits)) init (B(maxFrameBits bits, default -> True))
  val txBitsLeft = Reg(UInt(log2Up(maxFrameBits + 1) bits)) init (0)
  val txdReg = Reg(Bool()) init (True)

  // TX FIFO
  val txFifo = StreamFifo(Bits(dataWidth bits), txDepth)
  txFifo.io.push.valid := io.tx.valid
  txFifo.io.push.payload := io.tx.payload
  io.tx.ready := txFifo.io.push.ready

  val txParityBit = Bool()
  if (isEvenParity) {
    txParityBit := txFifo.io.pop.payload.xorR
  } else if (isOddParity) {
    txParityBit := !txFifo.io.pop.payload.xorR
  } else {
    txParityBit := False
  }

  val txFrameBits = Bits(maxFrameBits bits)
  txFrameBits := B(maxFrameBits bits, default -> True)
  txFrameBits(0) := False
  txFrameBits(dataWidth downto 1) := txFifo.io.pop.payload
  if (hasParity) {
    txFrameBits(1 + dataWidth) := txParityBit
  }

  val txFrameLength = U(
    if (hasParity) 1 + dataWidth + 1 + stopBits else 1 + dataWidth + stopBits,
    log2Up(maxFrameBits + 1) bits
  )

  io.txd := txdReg
  txFifo.io.pop.ready := !txBusy

  when(!txBusy) {
    txStateView := TxState.IDLE
    txdReg := True
    when(txFifo.io.pop.valid) {
      txBusy := True
      txStateView := TxState.SHIFT
      txShifter := txFrameBits
      txBitsLeft := txFrameLength
    }
  } otherwise {
    txStateView := TxState.SHIFT
    when(baudGen.io.tick) {
      txdReg := txShifter(0)
      txShifter := (B"1" ## txShifter(maxFrameBits - 1 downto 1)).asBits
      when(txBitsLeft === 1) {
        txBitsLeft := 0
        txBusy := False
      } otherwise {
        txBitsLeft := txBitsLeft - 1
      }
    }
  }

  io.txEmpty := (txFifo.io.occupancy === 0) && !txBusy

  // ----------------------------
  // RX: LineSync -> StartQualifier -> BitSampler -> FrameChecker -> StreamFifo
  // ----------------------------
  val rxdMeta = RegNext(io.rxd) init (True)
  val rxdSync = RegNext(rxdMeta) init (True)
  val rxdPrev = RegNext(rxdSync) init (True)
  val fallingEdge = rxdPrev && !rxdSync

  // Break detection registers (declared early for RX pipeline gating)
  val breakDetectedReg = Reg(Bool()) init (False)
  val breakCounter = Reg(UInt(log2Up(breakThreshold + 1) bits)) init (0)
  val breakDetect = breakCounter >= breakThreshold
  val breakClearDelay = Reg(UInt(log2Up(defaultDivisor * 3) bits)) init (0)

  val rxStartStateView = Reg(RxStartState()) init (RxStartState.IDLE)
  val rxSampleStateView = Reg(RxSampleState()) init (RxSampleState.IDLE)

  val startPulse = Bool()
  val edgePulse = Bool()
  startPulse := False
  edgePulse := False

  val rxDataBits = Reg(Bits(dataWidth bits)) init (0)
  val rxParityBit = Reg(Bool()) init (False)
  val stopLowSeen = Reg(Bool()) init (False)
  val bitCounter = Reg(UInt(log2Up(dataWidth max stopBits) bits)) init (0)
  val halfPhase = Reg(Bool()) init (False)
  val frameDone = Bool()
  frameDone := False

  val rxSamplingBusy = rxSampleStateView =/= RxSampleState.IDLE

  // Abort RX pipeline during break condition
  when(breakDetectedReg && rxSamplingBusy) {
    rxSampleStateView := RxSampleState.IDLE
    halfPhase := False
  }

  switch(rxStartStateView) {
    is(RxStartState.IDLE) {
      when(fallingEdge && !rxSamplingBusy && !breakDetectedReg) {
        edgePulse := True
        baudGen.io.alignHalf := True
        rxStartStateView := RxStartState.CONFIRM
      }
    }
    is(RxStartState.CONFIRM) {
      when(baudGen.io.halfTick) {
        when(!rxdSync && !breakDetectedReg) {
          startPulse := True
        }
        rxStartStateView := RxStartState.IDLE
      }
    }
  }

  when(baudGen.io.halfTick && rxSamplingBusy) {
    halfPhase := !halfPhase
  }
  val samplePoint = baudGen.io.halfTick && halfPhase

  switch(rxSampleStateView) {
    is(RxSampleState.IDLE) {
      halfPhase := False
      when(startPulse && !breakDetectedReg) {
        bitCounter := 0
        stopLowSeen := False
        rxSampleStateView := RxSampleState.DATA
      }
    }

    is(RxSampleState.DATA) {
      when(samplePoint) {
        rxDataBits(bitCounter) := rxdSync
        when(bitCounter === dataWidth - 1) {
          bitCounter := 0
          if (hasParity) {
            rxSampleStateView := RxSampleState.PARITY
          } else {
            rxSampleStateView := RxSampleState.STOP
          }
        } otherwise {
          bitCounter := bitCounter + 1
        }
      }
    }

    is(RxSampleState.PARITY) {
      when(samplePoint) {
        rxParityBit := rxdSync
        bitCounter := 0
        rxSampleStateView := RxSampleState.STOP
      }
    }

    is(RxSampleState.STOP) {
      when(samplePoint) {
        when(!rxdSync) {
          stopLowSeen := True
        }
        when(bitCounter === stopBits - 1) {
          frameDone := True
          rxSampleStateView := RxSampleState.IDLE
        } otherwise {
          bitCounter := bitCounter + 1
        }
      }
    }
  }

  val expectedParity = Bool()
  if (isEvenParity) {
    expectedParity := rxDataBits.xorR
  } else if (isOddParity) {
    expectedParity := !rxDataBits.xorR
  } else {
    expectedParity := False
  }

  val parityErr = Bool()
  if (hasParity) {
    parityErr := rxParityBit =/= expectedParity
  } else {
    parityErr := False
  }

  val stopLowNow = (rxSampleStateView === RxSampleState.STOP) && samplePoint && !rxdSync
  val frameErr = stopLowSeen || stopLowNow

  // RX FIFO for buffering received data with configurable depth
  val rxFifo = StreamFifo(Bits(dataWidth bits), rxDepth)
  rxFifo.io.push.valid := frameDone && !breakDetectedReg
  rxFifo.io.push.payload := rxDataBits
  rxFifo.io.flush := breakDetect && !RegNext(breakDetect, False)

  io.rx.valid := rxFifo.io.pop.valid
  io.rx.payload := rxFifo.io.pop.payload
  rxFifo.io.pop.ready := io.rx.ready

  // ----------------------------
  // Error flags with auto-clear on new frame
  // ----------------------------
  val parityErrorReg = Reg(Bool()) init (False)
  val frameErrorReg = Reg(Bool()) init (False)
  val overflowErrorReg = Reg(Bool()) init (False)

  when(!rxdSync) {
    // RX is low - count and set break flag
    when(breakCounter < breakThreshold) {
      breakCounter := breakCounter + 1
    }
    when(breakDetect) {
      breakDetectedReg := True
    }
    // Reset clear delay while RX is low
    breakClearDelay := 0
  } otherwise {
    // RX is high - reset break counter
    breakCounter := 0
    // Delay before clearing break flag
    when(breakDetectedReg) {
      breakClearDelay := breakClearDelay + 1
      when(breakClearDelay >= (defaultDivisor * 2)) {
        breakDetectedReg := False
      }
    }
  }

  when(edgePulse) {
    parityErrorReg := False
    frameErrorReg := False
    overflowErrorReg := False
    // Don't auto-clear break error on edge
  }

  when(frameDone && !breakDetectedReg) {
    parityErrorReg := parityErr
    frameErrorReg := frameErr
  }

  when(frameDone && !rxFifo.io.push.ready && !breakDetectedReg) {
    overflowErrorReg := True
  }

  io.parityError := parityErrorReg
  io.frameError := frameErrorReg
  io.overflowError := overflowErrorReg
  io.breakDetected := breakDetectedReg
}

object UartCtrl {
  def main(args: Array[String]): Unit = {
    val config = SpinalConfig(targetDirectory = "rtl")
    config.generateVerilog(new UartCtrl(UartCtrlGenerics(parity = ParityType.NONE)))
  }
}

# UART Controller in SpinalHDL

## Overview
A fully-featured UART controller implemented in SpinalHDL with configurable baud rate, data width, stop bits, parity, and RX FIFO depth.

## Features
- **Configurable baud rate** via clock divisor (runtime adjustable)
- **Configurable data width** (5-9 bits, default: 8)
- **Configurable stop bits** (1-2 bits, default: 1)
- **Configurable parity** (NONE/EVEN/ODD, default: NONE)
- **Configurable RX FIFO depth** (default: 4)
- **Custom divisor width** for dynamic baud rate switching
- **Break detection** (RX low for >12 bit times)
- **Error detection**: parity error, frame error, overflow error
- **Stream interfaces** with backpressure support
- **Metastability protection** via triple-register synchronization

## File Structure
```
src/main/scala/UartCtrl.scala    # Main UART controller module
src/test/scala/UartCtrlTest.scala # Comprehensive test suite
build.sbt                        # SBT build configuration
project/build.properties         # SBT version configuration
CLAUDE.md                        # Detailed design documentation
README.md                        # This file
```

## Configuration Parameters

### `UartCtrlGenerics`
| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `clockFrequency` | HertzNumber | 50 MHz | System clock frequency |
| `baudRate` | HertzNumber | 115200 Hz | Default baud rate |
| `dataWidth` | Int | 8 | Data bits per frame (5-9) |
| `stopBits` | Int | 1 | Stop bits per frame (1-2) |
| `parity` | Enum | NONE | Parity type (NONE/EVEN/ODD) |
| `rxDepth` | Int | 4 | RX FIFO depth (>=1) |
| `divWidth` | Int | -1 | Baud divisor width (-1=auto) |

## I/O Ports

| Signal | Direction | Description |
|--------|-----------|-------------|
| `txd` | out | Transmit data line |
| `rxd` | in | Receive data line |
| `tx` | slave Stream | TX data input with backpressure |
| `rx` | master Stream | RX data output with backpressure |
| `baudDivisor` | in UInt | Baud rate divisor (runtime configurable) |
| `parityError` | out Bool | Parity error flag |
| `frameError` | out Bool | Frame error flag (stop bit error) |
| `overflowError` | out Bool | RX FIFO overflow flag |
| `breakDetected` | out Bool | Break condition detected |

## Usage

### Generate Verilog
```bash
# Using SBT (default)
sbt "runMain UartCtrl"

# Output: rtl/UartCtrl.v
```

### Run Tests
```bash
# Run all tests with SBT
sbt ";Test/compile;Test/runMain UartCtrlTest"

# Tests include:
# 1.  Basic loopback
# 2.  Parity NONE skip verification
# 3.  Parity error detection (EVEN/ODD)
# 4.  Frame error detection
# 5.  Overflow error detection
# 6.  Back-to-back frames
# 7.  Random data streams
# 8.  Error flag auto-clear
# 9.  Data width variations (5-9 bits)
# 10. Stop bit variations (1-2 bits)
# 11. Baud rate configuration
# 12. Boundary conditions
# 13. Consecutive error recovery
# 14. FIFO stress test
# 15. Break detection
# 16. Dynamic baud rate (custom divWidth)
# 17. Custom RX FIFO depth
```

### Example Instantiation
```scala
// Default configuration
val uart = new UartCtrl(UartCtrlGenerics())

// Custom configuration
val uart = new UartCtrl(UartCtrlGenerics(
  clockFrequency = 100 MHz,
  baudRate = 921600 Hz,
  dataWidth = 8,
  stopBits = 1,
  parity = ParityType.EVEN,
  rxDepth = 16,
  divWidth = 16  // Support wider baud rate range
))
```

## Architecture

### TX Path
1. **FrameBuilder**: Constructs complete UART frame with start bit, data bits, parity (if enabled), and stop bits
2. **Serializer**: State machine shifts out frame bits LSB-first on baud tick

### RX Path (Five-Stage Pipeline)
1. **LineSync**: Triple-register synchronization for metastability protection
2. **StartQualifier**: Validates start bit with half-bit confirmation
3. **BitSampler**: Samples bits at bit centers using half-tick phase alignment
4. **FrameChecker**: Validates parity and stop bits
5. **StreamFifo**: Configurable-depth RX buffering

### Error Handling
- **Parity Error**: Received parity mismatch
- **Frame Error**: Stop bit(s) not high
- **Overflow Error**: RX FIFO full when new frame arrives
- **Break Error**: RX low for >12 bit times
- All error flags auto-clear on new frame start (except break, which clears when RX returns high)

## Dependencies
- SpinalHDL 1.14.1
- Scala 2.11.12
- SBT 1.8.0

## License
MIT License

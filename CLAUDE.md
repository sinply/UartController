# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build and Development Commands

This project supports both SBT and Mill build tools. Generated Verilog files are placed in the `rtl/` directory.

### Generating Verilog
```bash
# Using SBT (default)
sbt "runMain UartCtrl"

# Using Mill
mill UartController.runMain UartCtrl
```

### Running Tests
```bash
# Run all tests with SBT
sbt ";Test/compile;Test/runMain UartCtrlTest"

# Run tests with Mill
mill UartController.test
```

### Test Structure
- Test file: `src/test/scala/UartCtrlTest.scala`
- Tests include:
  1. Basic loopback
  2. Parity NONE skip verification
  3. Parity error detection (EVEN/ODD)
  4. Frame error detection
  5. Overflow error detection
  6. Back-to-back frames
  7. Random data streams
  8. Error flag auto-clear
  9. Data width variations (5-9 bits)
  10. Stop bit variations (1-2 bits)
  11. Baud rate configuration
  12. Boundary conditions
  13. Consecutive error recovery
  14. FIFO stress test
  15. Break detection
  16. Dynamic baud rate (custom divWidth)
  17. Custom RX FIFO depth

### Clean Build
```bash
# Clean SBT targets
sbt clean

# Clean Mill targets
mill clean
```

## Architecture Overview

### Module Hierarchy
- `UartCtrlGenerics`: Configuration parameters
  - `clockFrequency`: System clock frequency (default: 50 MHz)
  - `baudRate`: Desired baud rate (default: 115200 Hz)
  - `dataWidth`: Data bits per frame (5-9, default: 8)
  - `stopBits`: Stop bits per frame (1-2, default: 1)
  - `parity`: Parity type (`NONE`, `EVEN`, `ODD`, default: `NONE`)
  - `rxDepth`: RX FIFO depth (default: 4)
  - `divWidth`: Baud divisor width, -1 for auto (default: -1)
- `BaudGen`: Shared baud rate generator with tick and half-tick outputs
- `UartCtrl`: Main UART controller module

### UartCtrl Internal Structure

#### Transmit (TX) Path
1. **FrameBuilder**: Constructs complete UART frame
   - Computes parity bit (EVEN/ODD/NONE)
   - Assembles start bit, data bits, parity bit (if enabled), stop bits
   - Calculates frame length based on parity configuration
2. **Serializer**: State machine that shifts out frame bits
   - States: `IDLE`, `SHIFT`
   - Shifts out LSB-first on `baudGen.io.tick`
   - Sets `io.tx.ready` only in IDLE state

#### Receive (RX) Path - Five-Stage Pipeline
1. **LineSync**: Triple-register synchronization for metastability protection
   - `rxdMeta` -> `rxdSync` -> `rxdPrev` pipeline
   - Detects falling edges with `fallingEdge = rxdPrev && !rxdSync`
2. **StartQualifier**: Validates start bit with half-bit confirmation
   - States: `IDLE`, `CONFIRM`
   - Aligns `baudGen.io.halfTick` phase to start edge
   - Issues `startPulse` only after confirming start bit at half-bit position
3. **BitSampler**: Samples bits at bit centers using half-tick phase
   - States: `IDLE`, `DATA`, `PARITY`, `STOP`
   - Uses `halfPhase` toggle to sample at centers (1.5, 2.5, ... bits)
   - Tracks `stopLowSeen` for frame error detection
4. **FrameChecker**: Validates parity and stop bits
   - Computes expected parity based on received data bits
   - Checks parity and stop bit errors
   - Outputs stream with `frameStrobe` signal
5. **StreamFifo**: RX buffering with configurable depth
   - Decouples reception rate from consumer readiness
   - Triggers `overflowError` when full and new frame arrives

#### Break Detection
- Counts consecutive low samples on RX line
- Triggers `breakDetected` when low persists for 12+ bit times
- Auto-clears when RX returns high

#### Error Handling
- **Parity Error**: Set when received parity bit doesn't match computed parity
- **Frame Error**: Set when any stop bit is low
- **Overflow Error**: Set when RX FIFO is full and new frame completes
- **Break Error**: Set when RX is low for extended period (>12 bit times)
- Error flags auto-clear on new falling edge detection (`startQualifier.edgePulse`)
- Break error clears when RX returns high

#### State Machine Enums
- `TxState`: `IDLE`, `SHIFT`
- `RxStartState`: `IDLE`, `CONFIRM`
- `RxSampleState`: `IDLE`, `DATA`, `PARITY`, `STOP`

### Key Design Notes
- **Baud Rate Generation**: Shared `BaudGen` with configurable divisor, provides `tick` (full-bit) and `halfTick` (half-bit) signals
- **Custom divWidth**: Allows wider divisor for dynamic baud rate switching
- **Bit Sampling**: Samples at bit centers (50% position) using half-tick phase alignment
- **Metastability Protection**: Triple synchronization on `rxd` input
- **Stream Interfaces**: Uses SpinalHDL `Stream` for TX input and RX output with backpressure support
- **Parameter Validation**: `require` statements validate generics

### I/O Signals
| Signal | Direction | Description |
|--------|-----------|-------------|
| `txd` | out | Transmit data line |
| `rxd` | in | Receive data line |
| `tx` | slave Stream | TX data input with backpressure |
| `rx` | master Stream | RX data output with backpressure |
| `baudDivisor` | in UInt | Baud rate divisor |
| `parityError` | out Bool | Parity error flag |
| `frameError` | out Bool | Frame error flag |
| `overflowError` | out Bool | RX FIFO overflow flag |
| `breakDetected` | out Bool | Break condition detected |

### File Organization
- `src/main/scala/UartCtrl.scala`: Main implementation
- `src/test/scala/UartCtrlTest.scala`: Comprehensive test suite
- `build.sbt`: SBT build configuration (primary)
- `rtl/`: Generated Verilog output directory

### Dependencies
- SpinalHDL 1.14.1
- Scala 2.11.12
- sbt 1.8.0

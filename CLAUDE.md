# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build and Development Commands

This project uses SBT with a WSL wrapper script. **Always use `scripts/sbtw.sh` instead of `sbt` directly.**

### Generating Verilog
```bash
# UART Controller
scripts/sbtw.sh run "runMain UartCtrl"

# APB I2C Controller (framework implementation)
scripts/sbtw.sh run "runMain apb_i2c.ApbI2cCtrlGen"
```

### Running Tests
```bash
# Run all tests
scripts/sbtw.sh test

# Run specific test
scripts/sbtw.sh run "testOnly UartCtrlTest"
```

### Other Commands
```bash
# Clean build artifacts
scripts/sbtw.sh run "clean"

# Check environment status
scripts/sbtw.sh check

# List available modules
scripts/sbtw.sh list
```

### Toolchain Versions
- SBT: 1.8.0
- Scala: 2.11.12
- SpinalHDL: 1.14.1

### Test Structure
- Test file: `src/test/scala/UartCtrlTest.scala`
- Comprehensive tests: loopback, parity, frame/overflow errors, back-to-back frames, data width variations, FIFO stress, break detection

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
- `src/test/scala/UartCtrlTest.scala`: Test suite
- `build.sbt`: SBT build configuration
- `rtl/`: Generated Verilog output

## APB I2C Controller

Located at `../APB_I2C_Controller/`. **Status: Framework implementation** - I2C state machine needs completion.

**Structure:**
- `I2cBus`: I2C bus interface implementing `IMasterSlave` trait
- `I2cMasterCore`: Core I2C logic (simplified skeleton)
- `ApbI2cCtrl`: APB3 slave interface (32-bit data width)

**Registers:**
| Offset | Register | Description |
|--------|----------|-------------|
| 0x00 | CTRL | Control (en, ien, sta, sto, rd, wr, ack) |
| 0x04 | STATUS | Status (rxack, busy, tip, ifl) |
| 0x08 | DATA | Data register |
| 0x0C | ADDR | I2C slave address |
| 0x10 | PRESCALE | Baud rate divisor |

## Design Patterns

- **IMasterSlave trait:** Bus interfaces implement this for proper direction handling with `master()`/`slave()` wrappers
- **Register initialization:** Use `RegInit` with explicit initial values or `.getZero`
- **State machines:** Define states using `SpinalEnum`, use `switch`/`is` for transitions
- **Clock domains:** Configure via `ClockDomainConfig` for reset kind and active level

## WSL Environment

`scripts/sbtw.sh` wraps Windows sbt via `cmd.exe` to handle WSL path issues. See `scripts/ENVIRONMENT.md` for details.

## Output

- Generated Verilog: `rtl/` directory
- Simulation artifacts: `simWorkspace/` (gitignored)

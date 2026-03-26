# Contributing to UART Controller

Thank you for your interest in contributing!

## How to Contribute

### Reporting Bugs
1. Check existing issues to avoid duplicates
2. Use the bug report template
3. Include SpinalHDL/Scala version and waveform if possible

### Requesting Features
1. Use the feature request template
2. Describe the use case clearly

### Submitting Changes
1. Fork the repository
2. Create a feature branch (`git checkout -b feature/amazing-feature`)
3. Make your changes
4. Run tests: `sbt ";Test/compile;Test/runMain UartCtrlTest"`
5. Commit with clear message
6. Push to your fork
7. Open a Pull Request

## Development Setup

```bash
# Clone the repository
git clone https://github.com/sinply/UartController.git

# Run tests
sbt ";Test/compile;Test/runMain UartCtrlTest"

# Generate Verilog
sbt "runMain UartCtrl"
```

## Code Style
- Follow Scala/SpinalHDL conventions
- Keep changes focused and minimal
- Add tests for new features

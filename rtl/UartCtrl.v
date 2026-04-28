// Generator : SpinalHDL v1.14.1    git head : e3230fe124f961bcb2b5fc35bcc23044a541c122
// Component : UartCtrl
// Git hash  : 5a182523977dadf1f56837c3445df76e1f235a86

`timescale 1ns/1ps

module UartCtrl (
  output wire          io_txd,
  input  wire          io_rxd,
  input  wire          io_tx_valid,
  output wire          io_tx_ready,
  input  wire [7:0]    io_tx_payload,
  output wire          io_rx_valid,
  input  wire          io_rx_ready,
  output wire [7:0]    io_rx_payload,
  input  wire [8:0]    io_baudDivisor,
  output wire          io_parityError,
  output wire          io_frameError,
  output wire          io_overflowError,
  output wire          io_breakDetected,
  output wire          io_txEmpty,
  input  wire          clk,
  input  wire          reset
);
  localparam TxState_IDLE = 1'd0;
  localparam TxState_SHIFT = 1'd1;
  localparam RxStartState_IDLE = 1'd0;
  localparam RxStartState_CONFIRM = 1'd1;
  localparam RxSampleState_IDLE = 2'd0;
  localparam RxSampleState_DATA = 2'd1;
  localparam RxSampleState_PARITY = 2'd2;
  localparam RxSampleState_STOP = 2'd3;

  reg                 baudGen_1_io_alignHalf;
  wire                txFifo_io_pop_ready;
  wire                rxFifo_io_push_valid;
  wire                rxFifo_io_flush;
  wire                baudGen_1_io_tick;
  wire                baudGen_1_io_halfTick;
  wire                txFifo_io_push_ready;
  wire                txFifo_io_pop_valid;
  wire       [7:0]    txFifo_io_pop_payload;
  wire       [2:0]    txFifo_io_occupancy;
  wire       [2:0]    txFifo_io_availability;
  wire                rxFifo_io_push_ready;
  wire                rxFifo_io_pop_valid;
  wire       [7:0]    rxFifo_io_pop_payload;
  wire       [2:0]    rxFifo_io_occupancy;
  wire       [2:0]    rxFifo_io_availability;
  reg        [0:0]    txStateView;
  reg                 txBusy;
  reg        [10:0]   txShifter;
  reg        [3:0]    txBitsLeft;
  reg                 txdReg;
  wire                txParityBit;
  reg        [10:0]   txFrameBits;
  wire       [3:0]    txFrameLength;
  wire                when_UartCtrl_l145;
  wire                when_UartCtrl_l159;
  reg                 rxdMeta;
  reg                 rxdSync;
  reg                 rxdPrev;
  wire                fallingEdge;
  reg                 breakDetectedReg;
  reg        [12:0]   breakCounter;
  wire                breakDetect;
  reg        [10:0]   breakClearDelay;
  reg        [0:0]    rxStartStateView;
  reg        [1:0]    rxSampleStateView;
  reg                 startPulse;
  reg                 edgePulse;
  reg        [7:0]    rxDataBits;
  reg                 rxParityBit;
  reg                 stopLowSeen;
  reg        [2:0]    bitCounter;
  reg                 halfPhase;
  reg                 frameDone;
  wire                rxSamplingBusy;
  wire                when_UartCtrl_l203;
  wire                when_UartCtrl_l210;
  wire                when_UartCtrl_l218;
  wire                when_UartCtrl_l226;
  wire                samplePoint;
  wire                when_UartCtrl_l234;
  wire                when_UartCtrl_l244;
  wire                when_UartCtrl_l267;
  wire                when_UartCtrl_l270;
  wire                expectedParity;
  wire                parityErr;
  wire                stopLowNow;
  wire                frameErr;
  reg                 breakDetect_regNext;
  reg                 parityErrorReg;
  reg                 frameErrorReg;
  reg                 overflowErrorReg;
  wire                when_UartCtrl_l316;
  wire                when_UartCtrl_l318;
  wire                when_UartCtrl_l332;
  wire                when_UartCtrl_l345;
  wire                when_UartCtrl_l350;
  `ifndef SYNTHESIS
  reg [39:0] txStateView_string;
  reg [55:0] rxStartStateView_string;
  reg [47:0] rxSampleStateView_string;
  `endif


  BaudGen baudGen_1 (
    .io_divisor   (io_baudDivisor[8:0]   ), //i
    .io_alignHalf (baudGen_1_io_alignHalf), //i
    .io_tick      (baudGen_1_io_tick     ), //o
    .io_halfTick  (baudGen_1_io_halfTick ), //o
    .clk          (clk                   ), //i
    .reset        (reset                 )  //i
  );
  StreamFifo txFifo (
    .io_push_valid   (io_tx_valid                ), //i
    .io_push_ready   (txFifo_io_push_ready       ), //o
    .io_push_payload (io_tx_payload[7:0]         ), //i
    .io_pop_valid    (txFifo_io_pop_valid        ), //o
    .io_pop_ready    (txFifo_io_pop_ready        ), //i
    .io_pop_payload  (txFifo_io_pop_payload[7:0] ), //o
    .io_flush        (1'b0                       ), //i
    .io_occupancy    (txFifo_io_occupancy[2:0]   ), //o
    .io_availability (txFifo_io_availability[2:0]), //o
    .clk             (clk                        ), //i
    .reset           (reset                      )  //i
  );
  StreamFifo rxFifo (
    .io_push_valid   (rxFifo_io_push_valid       ), //i
    .io_push_ready   (rxFifo_io_push_ready       ), //o
    .io_push_payload (rxDataBits[7:0]            ), //i
    .io_pop_valid    (rxFifo_io_pop_valid        ), //o
    .io_pop_ready    (io_rx_ready                ), //i
    .io_pop_payload  (rxFifo_io_pop_payload[7:0] ), //o
    .io_flush        (rxFifo_io_flush            ), //i
    .io_occupancy    (rxFifo_io_occupancy[2:0]   ), //o
    .io_availability (rxFifo_io_availability[2:0]), //o
    .clk             (clk                        ), //i
    .reset           (reset                      )  //i
  );
  `ifndef SYNTHESIS
  always @(*) begin
    case(txStateView)
      TxState_IDLE : txStateView_string = "IDLE ";
      TxState_SHIFT : txStateView_string = "SHIFT";
      default : txStateView_string = "?????";
    endcase
  end
  always @(*) begin
    case(rxStartStateView)
      RxStartState_IDLE : rxStartStateView_string = "IDLE   ";
      RxStartState_CONFIRM : rxStartStateView_string = "CONFIRM";
      default : rxStartStateView_string = "???????";
    endcase
  end
  always @(*) begin
    case(rxSampleStateView)
      RxSampleState_IDLE : rxSampleStateView_string = "IDLE  ";
      RxSampleState_DATA : rxSampleStateView_string = "DATA  ";
      RxSampleState_PARITY : rxSampleStateView_string = "PARITY";
      RxSampleState_STOP : rxSampleStateView_string = "STOP  ";
      default : rxSampleStateView_string = "??????";
    endcase
  end
  `endif

  always @(*) begin
    baudGen_1_io_alignHalf = 1'b0;
    case(rxStartStateView)
      RxStartState_IDLE : begin
        if(when_UartCtrl_l210) begin
          baudGen_1_io_alignHalf = 1'b1;
        end
      end
      default : begin
      end
    endcase
  end

  assign io_tx_ready = txFifo_io_push_ready;
  assign txParityBit = 1'b0;
  always @(*) begin
    txFrameBits = 11'h7ff;
    txFrameBits[0] = 1'b0;
    txFrameBits[8 : 1] = txFifo_io_pop_payload;
  end

  assign txFrameLength = 4'b1010;
  assign io_txd = txdReg;
  assign txFifo_io_pop_ready = (! txBusy);
  assign when_UartCtrl_l145 = (! txBusy);
  assign when_UartCtrl_l159 = (txBitsLeft == 4'b0001);
  assign io_txEmpty = ((txFifo_io_occupancy == 3'b000) && (! txBusy));
  assign fallingEdge = (rxdPrev && (! rxdSync));
  assign breakDetect = (13'h1458 <= breakCounter);
  always @(*) begin
    startPulse = 1'b0;
    case(rxStartStateView)
      RxStartState_IDLE : begin
      end
      default : begin
        if(baudGen_1_io_halfTick) begin
          if(when_UartCtrl_l218) begin
            startPulse = 1'b1;
          end
        end
      end
    endcase
  end

  always @(*) begin
    edgePulse = 1'b0;
    case(rxStartStateView)
      RxStartState_IDLE : begin
        if(when_UartCtrl_l210) begin
          edgePulse = 1'b1;
        end
      end
      default : begin
      end
    endcase
  end

  always @(*) begin
    frameDone = 1'b0;
    case(rxSampleStateView)
      RxSampleState_IDLE : begin
      end
      RxSampleState_DATA : begin
      end
      RxSampleState_PARITY : begin
      end
      default : begin
        if(samplePoint) begin
          if(when_UartCtrl_l270) begin
            frameDone = 1'b1;
          end
        end
      end
    endcase
  end

  assign rxSamplingBusy = (rxSampleStateView != RxSampleState_IDLE);
  assign when_UartCtrl_l203 = (breakDetectedReg && rxSamplingBusy);
  assign when_UartCtrl_l210 = ((fallingEdge && (! rxSamplingBusy)) && (! breakDetectedReg));
  assign when_UartCtrl_l218 = ((! rxdSync) && (! breakDetectedReg));
  assign when_UartCtrl_l226 = (baudGen_1_io_halfTick && rxSamplingBusy);
  assign samplePoint = (baudGen_1_io_halfTick && halfPhase);
  assign when_UartCtrl_l234 = (startPulse && (! breakDetectedReg));
  assign when_UartCtrl_l244 = (bitCounter == 3'b111);
  assign when_UartCtrl_l267 = (! rxdSync);
  assign when_UartCtrl_l270 = (bitCounter == 3'b000);
  assign expectedParity = 1'b0;
  assign parityErr = 1'b0;
  assign stopLowNow = (((rxSampleStateView == RxSampleState_STOP) && samplePoint) && (! rxdSync));
  assign frameErr = (stopLowSeen || stopLowNow);
  assign rxFifo_io_push_valid = (frameDone && (! breakDetectedReg));
  assign rxFifo_io_flush = (breakDetect && (! breakDetect_regNext));
  assign io_rx_valid = rxFifo_io_pop_valid;
  assign io_rx_payload = rxFifo_io_pop_payload;
  assign when_UartCtrl_l316 = (! rxdSync);
  assign when_UartCtrl_l318 = (breakCounter < 13'h1458);
  assign when_UartCtrl_l332 = (11'h364 <= breakClearDelay);
  assign when_UartCtrl_l345 = (frameDone && (! breakDetectedReg));
  assign when_UartCtrl_l350 = ((frameDone && (! rxFifo_io_push_ready)) && (! breakDetectedReg));
  assign io_parityError = parityErrorReg;
  assign io_frameError = frameErrorReg;
  assign io_overflowError = overflowErrorReg;
  assign io_breakDetected = breakDetectedReg;
  always @(posedge clk or posedge reset) begin
    if(reset) begin
      txStateView <= TxState_IDLE;
      txBusy <= 1'b0;
      txShifter <= 11'h7ff;
      txBitsLeft <= 4'b0000;
      txdReg <= 1'b1;
      rxdMeta <= 1'b1;
      rxdSync <= 1'b1;
      rxdPrev <= 1'b1;
      breakDetectedReg <= 1'b0;
      breakCounter <= 13'h0;
      breakClearDelay <= 11'h0;
      rxStartStateView <= RxStartState_IDLE;
      rxSampleStateView <= RxSampleState_IDLE;
      rxDataBits <= 8'h0;
      rxParityBit <= 1'b0;
      stopLowSeen <= 1'b0;
      bitCounter <= 3'b000;
      halfPhase <= 1'b0;
      breakDetect_regNext <= 1'b0;
      parityErrorReg <= 1'b0;
      frameErrorReg <= 1'b0;
      overflowErrorReg <= 1'b0;
    end else begin
      if(when_UartCtrl_l145) begin
        txStateView <= TxState_IDLE;
        txdReg <= 1'b1;
        if(txFifo_io_pop_valid) begin
          txBusy <= 1'b1;
          txStateView <= TxState_SHIFT;
          txShifter <= txFrameBits;
          txBitsLeft <= txFrameLength;
        end
      end else begin
        txStateView <= TxState_SHIFT;
        if(baudGen_1_io_tick) begin
          txdReg <= txShifter[0];
          txShifter <= {1'b1,txShifter[10 : 1]};
          if(when_UartCtrl_l159) begin
            txBitsLeft <= 4'b0000;
            txBusy <= 1'b0;
          end else begin
            txBitsLeft <= (txBitsLeft - 4'b0001);
          end
        end
      end
      rxdMeta <= io_rxd;
      rxdSync <= rxdMeta;
      rxdPrev <= rxdSync;
      if(when_UartCtrl_l203) begin
        rxSampleStateView <= RxSampleState_IDLE;
        halfPhase <= 1'b0;
      end
      case(rxStartStateView)
        RxStartState_IDLE : begin
          if(when_UartCtrl_l210) begin
            rxStartStateView <= RxStartState_CONFIRM;
          end
        end
        default : begin
          if(baudGen_1_io_halfTick) begin
            rxStartStateView <= RxStartState_IDLE;
          end
        end
      endcase
      if(when_UartCtrl_l226) begin
        halfPhase <= (! halfPhase);
      end
      case(rxSampleStateView)
        RxSampleState_IDLE : begin
          halfPhase <= 1'b0;
          if(when_UartCtrl_l234) begin
            bitCounter <= 3'b000;
            stopLowSeen <= 1'b0;
            rxSampleStateView <= RxSampleState_DATA;
          end
        end
        RxSampleState_DATA : begin
          if(samplePoint) begin
            rxDataBits[bitCounter] <= rxdSync;
            if(when_UartCtrl_l244) begin
              bitCounter <= 3'b000;
              rxSampleStateView <= RxSampleState_STOP;
            end else begin
              bitCounter <= (bitCounter + 3'b001);
            end
          end
        end
        RxSampleState_PARITY : begin
          if(samplePoint) begin
            rxParityBit <= rxdSync;
            bitCounter <= 3'b000;
            rxSampleStateView <= RxSampleState_STOP;
          end
        end
        default : begin
          if(samplePoint) begin
            if(when_UartCtrl_l267) begin
              stopLowSeen <= 1'b1;
            end
            if(when_UartCtrl_l270) begin
              rxSampleStateView <= RxSampleState_IDLE;
            end else begin
              bitCounter <= (bitCounter + 3'b001);
            end
          end
        end
      endcase
      breakDetect_regNext <= breakDetect;
      if(when_UartCtrl_l316) begin
        if(when_UartCtrl_l318) begin
          breakCounter <= (breakCounter + 13'h0001);
        end
        if(breakDetect) begin
          breakDetectedReg <= 1'b1;
        end
        breakClearDelay <= 11'h0;
      end else begin
        breakCounter <= 13'h0;
        if(breakDetectedReg) begin
          breakClearDelay <= (breakClearDelay + 11'h001);
          if(when_UartCtrl_l332) begin
            breakDetectedReg <= 1'b0;
          end
        end
      end
      if(edgePulse) begin
        parityErrorReg <= 1'b0;
        frameErrorReg <= 1'b0;
        overflowErrorReg <= 1'b0;
      end
      if(when_UartCtrl_l345) begin
        parityErrorReg <= parityErr;
        frameErrorReg <= frameErr;
      end
      if(when_UartCtrl_l350) begin
        overflowErrorReg <= 1'b1;
      end
    end
  end


endmodule

//StreamFifo_1 replaced by StreamFifo

module StreamFifo (
  input  wire          io_push_valid,
  output wire          io_push_ready,
  input  wire [7:0]    io_push_payload,
  output wire          io_pop_valid,
  input  wire          io_pop_ready,
  output wire [7:0]    io_pop_payload,
  input  wire          io_flush,
  output wire [2:0]    io_occupancy,
  output wire [2:0]    io_availability,
  input  wire          clk,
  input  wire          reset
);

  reg        [7:0]    logic_ram_spinal_port1;
  reg                 _zz_1;
  wire                logic_ptr_doPush;
  wire                logic_ptr_doPop;
  wire                logic_ptr_full;
  wire                logic_ptr_empty;
  reg        [2:0]    logic_ptr_push;
  reg        [2:0]    logic_ptr_pop;
  wire       [2:0]    logic_ptr_occupancy;
  wire       [2:0]    logic_ptr_popOnIo;
  wire                when_Stream_l1555;
  reg                 logic_ptr_wentUp;
  wire                io_push_fire;
  wire                logic_push_onRam_write_valid;
  wire       [1:0]    logic_push_onRam_write_payload_address;
  wire       [7:0]    logic_push_onRam_write_payload_data;
  wire                logic_pop_addressGen_valid;
  reg                 logic_pop_addressGen_ready;
  wire       [1:0]    logic_pop_addressGen_payload;
  wire                logic_pop_addressGen_fire;
  wire                logic_pop_sync_readArbitation_valid;
  wire                logic_pop_sync_readArbitation_ready;
  wire       [1:0]    logic_pop_sync_readArbitation_payload;
  reg                 logic_pop_addressGen_rValid;
  reg        [1:0]    logic_pop_addressGen_rData;
  wire                when_Stream_l477;
  wire                logic_pop_sync_readPort_cmd_valid;
  wire       [1:0]    logic_pop_sync_readPort_cmd_payload;
  wire       [7:0]    logic_pop_sync_readPort_rsp;
  wire                logic_pop_addressGen_toFlowFire_valid;
  wire       [1:0]    logic_pop_addressGen_toFlowFire_payload;
  wire                logic_pop_sync_readArbitation_translated_valid;
  wire                logic_pop_sync_readArbitation_translated_ready;
  wire       [7:0]    logic_pop_sync_readArbitation_translated_payload;
  wire                logic_pop_sync_readArbitation_fire;
  reg        [2:0]    logic_pop_sync_popReg;
  reg [7:0] logic_ram [0:3];

  always @(posedge clk) begin
    if(_zz_1) begin
      logic_ram[logic_push_onRam_write_payload_address] <= logic_push_onRam_write_payload_data;
    end
  end

  always @(posedge clk) begin
    if(logic_pop_sync_readPort_cmd_valid) begin
      logic_ram_spinal_port1 <= logic_ram[logic_pop_sync_readPort_cmd_payload];
    end
  end

  always @(*) begin
    _zz_1 = 1'b0;
    if(logic_push_onRam_write_valid) begin
      _zz_1 = 1'b1;
    end
  end

  assign when_Stream_l1555 = (logic_ptr_doPush != logic_ptr_doPop);
  assign logic_ptr_full = (((logic_ptr_push ^ logic_ptr_popOnIo) ^ 3'b100) == 3'b000);
  assign logic_ptr_empty = (logic_ptr_push == logic_ptr_pop);
  assign logic_ptr_occupancy = (logic_ptr_push - logic_ptr_popOnIo);
  assign io_push_ready = (! logic_ptr_full);
  assign io_push_fire = (io_push_valid && io_push_ready);
  assign logic_ptr_doPush = io_push_fire;
  assign logic_push_onRam_write_valid = io_push_fire;
  assign logic_push_onRam_write_payload_address = logic_ptr_push[1:0];
  assign logic_push_onRam_write_payload_data = io_push_payload;
  assign logic_pop_addressGen_valid = (! logic_ptr_empty);
  assign logic_pop_addressGen_payload = logic_ptr_pop[1:0];
  assign logic_pop_addressGen_fire = (logic_pop_addressGen_valid && logic_pop_addressGen_ready);
  assign logic_ptr_doPop = logic_pop_addressGen_fire;
  always @(*) begin
    logic_pop_addressGen_ready = logic_pop_sync_readArbitation_ready;
    if(when_Stream_l477) begin
      logic_pop_addressGen_ready = 1'b1;
    end
  end

  assign when_Stream_l477 = (! logic_pop_sync_readArbitation_valid);
  assign logic_pop_sync_readArbitation_valid = logic_pop_addressGen_rValid;
  assign logic_pop_sync_readArbitation_payload = logic_pop_addressGen_rData;
  assign logic_pop_sync_readPort_rsp = logic_ram_spinal_port1;
  assign logic_pop_addressGen_toFlowFire_valid = logic_pop_addressGen_fire;
  assign logic_pop_addressGen_toFlowFire_payload = logic_pop_addressGen_payload;
  assign logic_pop_sync_readPort_cmd_valid = logic_pop_addressGen_toFlowFire_valid;
  assign logic_pop_sync_readPort_cmd_payload = logic_pop_addressGen_toFlowFire_payload;
  assign logic_pop_sync_readArbitation_translated_valid = logic_pop_sync_readArbitation_valid;
  assign logic_pop_sync_readArbitation_ready = logic_pop_sync_readArbitation_translated_ready;
  assign logic_pop_sync_readArbitation_translated_payload = logic_pop_sync_readPort_rsp;
  assign io_pop_valid = logic_pop_sync_readArbitation_translated_valid;
  assign logic_pop_sync_readArbitation_translated_ready = io_pop_ready;
  assign io_pop_payload = logic_pop_sync_readArbitation_translated_payload;
  assign logic_pop_sync_readArbitation_fire = (logic_pop_sync_readArbitation_valid && logic_pop_sync_readArbitation_ready);
  assign logic_ptr_popOnIo = logic_pop_sync_popReg;
  assign io_occupancy = logic_ptr_occupancy;
  assign io_availability = (3'b100 - logic_ptr_occupancy);
  always @(posedge clk or posedge reset) begin
    if(reset) begin
      logic_ptr_push <= 3'b000;
      logic_ptr_pop <= 3'b000;
      logic_ptr_wentUp <= 1'b0;
      logic_pop_addressGen_rValid <= 1'b0;
      logic_pop_sync_popReg <= 3'b000;
    end else begin
      if(when_Stream_l1555) begin
        logic_ptr_wentUp <= logic_ptr_doPush;
      end
      if(io_flush) begin
        logic_ptr_wentUp <= 1'b0;
      end
      if(logic_ptr_doPush) begin
        logic_ptr_push <= (logic_ptr_push + 3'b001);
      end
      if(logic_ptr_doPop) begin
        logic_ptr_pop <= (logic_ptr_pop + 3'b001);
      end
      if(io_flush) begin
        logic_ptr_push <= 3'b000;
        logic_ptr_pop <= 3'b000;
      end
      if(logic_pop_addressGen_ready) begin
        logic_pop_addressGen_rValid <= logic_pop_addressGen_valid;
      end
      if(io_flush) begin
        logic_pop_addressGen_rValid <= 1'b0;
      end
      if(logic_pop_sync_readArbitation_fire) begin
        logic_pop_sync_popReg <= logic_ptr_pop;
      end
      if(io_flush) begin
        logic_pop_sync_popReg <= 3'b000;
      end
    end
  end

  always @(posedge clk) begin
    if(logic_pop_addressGen_ready) begin
      logic_pop_addressGen_rData <= logic_pop_addressGen_payload;
    end
  end


endmodule

module BaudGen (
  input  wire [8:0]    io_divisor,
  input  wire          io_alignHalf,
  output wire          io_tick,
  output wire          io_halfTick,
  input  wire          clk,
  input  wire          reset
);

  wire       [7:0]    _zz_halfDivisor;
  wire       [8:0]    _zz_safeDivisor;
  wire       [8:0]    safeDivisor;
  wire       [8:0]    halfDivisor;
  wire       [8:0]    halfReload;
  reg        [8:0]    tickCounter;
  reg        [8:0]    halfCounter;

  assign _zz_halfDivisor = (safeDivisor >>> 1'd1);
  assign _zz_safeDivisor = 9'h002;
  assign safeDivisor = ((io_divisor < _zz_safeDivisor) ? _zz_safeDivisor : io_divisor);
  assign halfDivisor = {1'd0, _zz_halfDivisor};
  assign halfReload = (halfDivisor - 9'h001);
  assign io_tick = (tickCounter == 9'h0);
  assign io_halfTick = (halfCounter == 9'h0);
  always @(posedge clk or posedge reset) begin
    if(reset) begin
      tickCounter <= 9'h1b1;
      halfCounter <= 9'h0d8;
    end else begin
      tickCounter <= (tickCounter - 9'h001);
      if(io_tick) begin
        tickCounter <= (safeDivisor - 9'h001);
      end
      halfCounter <= (halfCounter - 9'h001);
      if(io_halfTick) begin
        halfCounter <= halfReload;
      end
      if(io_alignHalf) begin
        halfCounter <= halfReload;
      end
    end
  end


endmodule

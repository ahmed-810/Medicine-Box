
#include <Wire.h>
#include <Servo.h>
#include <LiquidCrystal_I2C.h>
#include <EEPROM.h>
#include <string.h>
#include <stdio.h>
#include <math.h>
#include <ThreeWire.h>
#include <RtcDS1302.h>
#include <HX711.h>
#include <DFRobotDFPlayerMini.h>

// ==================================================
// MEDICINE BOX
// ARDUINO MEGA 2560 + DS1302 + HC-05
// ==================================================

#define BT Serial1

const unsigned long BT_BAUD = 9600;
const unsigned long BT_STATUS_INTERVAL_MS = 2000;

ThreeWire rtcWire(22, 23, 24);
RtcDS1302<ThreeWire> rtc(rtcWire);


LiquidCrystal_I2C lcd(0x27, 16, 2);

// MP3-TF-16P / DFPlayer Mini on Mega Serial3:
// Mega TX3 (D14) -> 1k resistor -> MP3 RX
// Mega RX3 (D15) <- MP3 TX, and GND must be common.
DFRobotDFPlayerMini mp3;
bool audioReady = false;

// Audio files must be placed in the microSD card folder /MP3
// using the exact numbered names listed in the instructions.
const byte AUDIO_STARTUP = 1;
const byte AUDIO_DOSE_DUE = 2;
const byte AUDIO_DOSE_TAKEN = 3;
const byte AUDIO_DOSE_MISSED = 4;

struct AudioEvent {
  byte type;
  byte doseIndex;
  unsigned long startAt;
};

const byte AUDIO_QUEUE_SIZE = 12;
AudioEvent audioQueue[AUDIO_QUEUE_SIZE];
byte audioQueueHead = 0;
byte audioQueueTail = 0;
byte audioQueueCount = 0;

bool audioSequenceActive = false;
bool audioTrackActive = false;
bool audioGapActive = false;
byte audioCurrentType = 0;
byte audioCurrentDose = 0;
byte audioStage = 0;
unsigned long audioTrackStartedAt = 0;
unsigned long audioGapStartedAt = 0;
const unsigned long AUDIO_GAP_MS = 500;
const unsigned long AUDIO_TRACK_FAILSAFE_MS = 60000;

// Pins
const byte BUTTON_PINS[4] = {2, 4, 7, 8};
const byte DOSE_LED_PINS[4] = {A0, A1, A2, A3};

const byte BUZZER_PIN = 10;
const byte STATUS_LED_PINS[2] = {11, 13};
const byte SETTINGS_BUTTON_PIN = 12;

// Servos are driven directly by the Mega (no Uno)
const byte SERVO_PINS[4] = {3, 5, 6, 9};

const byte CLOSED_ANGLE = 0;
const byte OPEN_ANGLE = 130;

Servo servos[4];

// Four independent load-cell channels (one per drawer).
// Requires the bogde/HX711 Arduino library.
const byte HX711_DOUT_PINS[4] = {25, 27, 29, 31};
const byte HX711_SCK_PINS[4]  = {26, 28, 30, 32};
HX711 scales[4];
bool scaleReady[4] = {false, false, false, false};
bool scaleCalibrated[4] = {false, false, false, false};
float scaleFactor[4] = {1.0, 1.0, 1.0, 1.0};
long scaleOffset[4] = {0, 0, 0, 0};
float weightBeforeOpen[4] = {0, 0, 0, 0};
bool weightBeforeValid[4] = {false, false, false, false};
const float DEFAULT_WEIGHT_THRESHOLD_G = 5.0;
float weightThresholdG = DEFAULT_WEIGHT_THRESHOLD_G;

// ==================================================
// BATTERY (optional) - reported to the app as BATTERY,percent,millivolts
// Set BATTERY_PIN to an analog pin (e.g. A4) once a battery is wired
// through a voltage divider. -1 = no battery sensor, nothing is sent.
// ==================================================
const int BATTERY_PIN = -1;
const float BATTERY_DIVIDER_RATIO = 2.0;   // (R1+R2)/R2, e.g. 2.0 for two equal resistors
const float BATTERY_EMPTY_V = 3.3;         // 0 %
const float BATTERY_FULL_V = 4.2;          // 100 %
const unsigned long BATTERY_INTERVAL_MS = 60000UL;
unsigned long lastBatterySend = 0;

// ==================================================
// UNEXPECTED REMOVAL (medicine taken out when no dose is due)
// Uses the load cells: a drop of at least the weight threshold in a
// drawer that is not pending sends EVENT,TAMPER,n to the app.
// ==================================================
const unsigned long TAMPER_CHECK_INTERVAL_MS = 3000;
float idleWeight[4] = {0, 0, 0, 0};
bool idleWeightValid[4] = {false, false, false, false};
byte tamperNext = 0;
unsigned long lastTamperCheck = 0;

// Timing
const unsigned long DEBOUNCE_MS = 40;
const unsigned long MESSAGE_INTERVAL_MS = 10000;
const unsigned long MESSAGE_DURATION_MS = 1000;
const unsigned long BUZZER_INTERVAL_MS = 350;

const uint32_t MISSED_AFTER_SECONDS =
    1UL * 60UL * 60UL;

// ==================================================
// DOSE SETTINGS
// ==================================================

const byte DEFAULT_HOURS[4] = {8, 12, 18, 22};

byte doseHour[4] = {8, 12, 18, 22};
byte doseMinute[4] = {0, 0, 0, 0};

byte doseCount = 4;

bool pending[4] = {false, false, false, false};
bool servoOpen[4] = {false, false, false, false};

uint32_t dueEpoch[4] = {0, 0, 0, 0};
bool missedLogged[4] = {false, false, false, false};

// Servo signal is detached after each movement completes.
const unsigned long SERVO_MOVE_TIME_MS = 700;
unsigned long servoDetachAt[4] = {0, 0, 0, 0};
bool servoDetachPending[4] = {false, false, false, false};

// One-shot "open this drawer in N minutes" requested by the app (every-X-hours mode).
// RAM only: the app re-sends the remaining time after every Bluetooth reconnect.
uint32_t nextInEpoch[4] = {0, 0, 0, 0};

int lastTriggerDay[4] = {-1, -1, -1, -1};
int lastTriggerMonth[4] = {-1, -1, -1, -1};
int lastTriggerYear[4] = {-1, -1, -1, -1};

// ==================================================
// EEPROM
// ==================================================

const int EEPROM_MAGIC_ADDRESS = 0;
const int EEPROM_COUNT_ADDRESS = 1;
const int EEPROM_SETTINGS_ADDRESS = 2;

const byte EEPROM_MAGIC = 0x5A;

const int LOG_MAGIC_ADDR = 20;
const int LOG_NEXT_ADDR = 22;
const int LOG_START_ADDR = 23;

const byte LOG_MAGIC = 0xB7;
const byte LOG_CAPACITY = 40;
const byte LOG_RECORD_SIZE = 8;

const byte EVENT_TAKEN = 1;
const byte EVENT_MISSED = 2;

// Persistent pending-dose records start after the 40-entry event log.
// Each dose uses: pending marker, missed marker, dueEpoch (4 bytes).
const int PENDING_EEPROM_ADDR =
    LOG_START_ADDR + LOG_CAPACITY * LOG_RECORD_SIZE;
const byte PENDING_MAGIC = 0xC3;
const byte PENDING_MAGIC_INV = 0x3C;
const byte PENDING_RECORD_SIZE = 6;

// Weight-sensor EEPROM area (does not overlap settings, event log,
// or persistent pending-dose records).
const int WEIGHT_CAL_MAGIC_ADDR = 368;
const byte WEIGHT_CAL_MAGIC = 0xD4;
const int WEIGHT_CAL_STATUS_ADDR = 369; // one bit per calibrated sensor
const int WEIGHT_CAL_START_ADDR = 370; // 8 bytes per sensor: float factor + long offset
const int WEIGHT_BASELINE_START_ADDR = 402; // 5 bytes per dose: float + valid marker
const int WEIGHT_THRESHOLD_ADDR = 422; // float

// ==================================================
// BUTTONS
// ==================================================

bool stableState[5] = {HIGH, HIGH, HIGH, HIGH, HIGH};
bool lastReading[5] = {HIGH, HIGH, HIGH, HIGH, HIGH};

unsigned long lastChange[5] = {0, 0, 0, 0, 0};

// ==================================================
// DISPLAY AND SETTINGS
// ==================================================

bool settingsMode = false;
byte settingsField = 0;
bool settingsChanged = false;
bool displayNeedsUpdate = true;

unsigned long lastMessageCycle = 0;
unsigned long messageStartedAt = 0;
unsigned long lastClockRefresh = 0;

bool showingMedicineMessage = false;
byte lastDisplayMode = 255;

// ==================================================
// ALARM
// ==================================================

unsigned long lastBuzzerToggle = 0;
bool buzzerState = false;

// ==================================================
// BLUETOOTH
// ==================================================

char btLine[64];
byte btLineLength = 0;

unsigned long lastBTStatus = 0;

// ==================================================
// TIME CONVERSION
// ==================================================

bool isLeapYear(uint16_t year) {
  return ((year % 4 == 0 && year % 100 != 0) ||
          (year % 400 == 0));
}

byte daysInMonthOf(uint16_t year, byte month) {

  const byte md[12] = {
    31, 28, 31, 30, 31, 30,
    31, 31, 30, 31, 30, 31
  };

  byte d = md[month - 1];

  if (month == 2 && isLeapYear(year)) d++;

  return d;
}

uint32_t rtcEpoch() {

  RtcDateTime dt = rtc.GetDateTime();

  uint32_t days = 0;

  for (uint16_t y = 1970; y < dt.Year(); y++) {
    days += isLeapYear(y) ? 366UL : 365UL;
  }

  const byte monthDays[12] = {
    31, 28, 31, 30, 31, 30,
    31, 31, 30, 31, 30, 31
  };

  for (byte m = 1; m < dt.Month(); m++) {

    days += monthDays[m - 1];

    if (m == 2 && isLeapYear(dt.Year())) {
      days++;
    }
  }

  days += dt.Day() - 1;

  return days * 86400UL
       + (uint32_t)dt.Hour() * 3600UL
       + (uint32_t)dt.Minute() * 60UL
       + dt.Second();
}

RtcDateTime epochToRtcDateTime(uint32_t epoch) {

  uint32_t days = epoch / 86400UL;
  uint32_t seconds = epoch % 86400UL;

  uint16_t year = 1970;

  while (true) {

    uint16_t daysInYear =
        isLeapYear(year) ? 366 : 365;

    if (days < daysInYear) break;

    days -= daysInYear;
    year++;
  }

  const byte monthDays[12] = {
    31, 28, 31, 30, 31, 30,
    31, 31, 30, 31, 30, 31
  };

  byte month = 1;

  while (month <= 12) {

    uint16_t daysInMonth = monthDays[month - 1];

    if (month == 2 && isLeapYear(year)) {
      daysInMonth++;
    }

    if (days < daysInMonth) break;

    days -= daysInMonth;
    month++;
  }

  byte day = (byte)days + 1;
  byte hour = seconds / 3600UL;
  byte minute = (seconds % 3600UL) / 60UL;
  byte second = seconds % 60UL;

  return RtcDateTime(
    year, month, day, hour, minute, second
  );
}

// ==================================================
// PERSISTENT PENDING DOSES AND WEIGHT SENSOR DATA
// ==================================================

void savePendingDoseState(byte i) {
  if (i >= 4) return;
  int a = PENDING_EEPROM_ADDR + (int)i * PENDING_RECORD_SIZE;
  EEPROM.update(a, pending[i] ? 0xA5 : 0x00);
  EEPROM.update(a + 1, missedLogged[i] ? 0x5A : 0x00);
  EEPROM.update(a + 2, (byte)(dueEpoch[i] & 0xFF));
  EEPROM.update(a + 3, (byte)((dueEpoch[i] >> 8) & 0xFF));
  EEPROM.update(a + 4, (byte)((dueEpoch[i] >> 16) & 0xFF));
  EEPROM.update(a + 5, (byte)((dueEpoch[i] >> 24) & 0xFF));
}

void loadPendingDoseStates() {
  for (byte i = 0; i < 4; i++) {
    int a = PENDING_EEPROM_ADDR + (int)i * PENDING_RECORD_SIZE;
    pending[i] = EEPROM.read(a) == 0xA5;
    missedLogged[i] = pending[i] && EEPROM.read(a + 1) == 0x5A;
    dueEpoch[i] = (uint32_t)EEPROM.read(a + 2)
                | ((uint32_t)EEPROM.read(a + 3) << 8)
                | ((uint32_t)EEPROM.read(a + 4) << 16)
                | ((uint32_t)EEPROM.read(a + 5) << 24);
    if (!pending[i]) {
      missedLogged[i] = false;
      dueEpoch[i] = 0;
    }
  }
}

void saveWeightCalibration(byte i) {
  if (i >= 4) return;
  EEPROM.update(WEIGHT_CAL_MAGIC_ADDR, WEIGHT_CAL_MAGIC);
  int a = WEIGHT_CAL_START_ADDR + (int)i * 8;
  EEPROM.put(a, scaleFactor[i]);
  EEPROM.put(a + 4, scaleOffset[i]);
  byte mask = EEPROM.read(WEIGHT_CAL_STATUS_ADDR);
  if (scaleCalibrated[i]) mask |= (1 << i);
  else mask &= ~(1 << i);
  EEPROM.update(WEIGHT_CAL_STATUS_ADDR, mask);
}

void loadWeightSettings() {
  bool valid = EEPROM.read(WEIGHT_CAL_MAGIC_ADDR) == WEIGHT_CAL_MAGIC;
  byte calibratedMask = valid ? EEPROM.read(WEIGHT_CAL_STATUS_ADDR) : 0;
  for (byte i = 0; i < 4; i++) {
    int a = WEIGHT_CAL_START_ADDR + (int)i * 8;
    if (valid) {
      EEPROM.get(a, scaleFactor[i]);
      EEPROM.get(a + 4, scaleOffset[i]);
      scaleCalibrated[i] = ((calibratedMask & (1 << i)) != 0) &&
          isfinite(scaleFactor[i]) && fabs(scaleFactor[i]) > 0.000001f;
    } else {
      scaleFactor[i] = 1.0f;
      scaleOffset[i] = 0;
      scaleCalibrated[i] = false;
    }
    int b = WEIGHT_BASELINE_START_ADDR + (int)i * 5;
    EEPROM.get(b, weightBeforeOpen[i]);
    weightBeforeValid[i] = EEPROM.read(b + 4) == 0xA5 && isfinite(weightBeforeOpen[i]);
  }
  EEPROM.get(WEIGHT_THRESHOLD_ADDR, weightThresholdG);
  if (!isfinite(weightThresholdG) || weightThresholdG < 0.1f || weightThresholdG > 100.0f) {
    weightThresholdG = DEFAULT_WEIGHT_THRESHOLD_G;
  }
}

void saveWeightBaseline(byte i) {
  if (i >= 4) return;
  int a = WEIGHT_BASELINE_START_ADDR + (int)i * 5;
  EEPROM.put(a, weightBeforeOpen[i]);
  EEPROM.update(a + 4, weightBeforeValid[i] ? 0xA5 : 0x00);
}

bool readWeightGrams(byte i, float &grams) {
  if (i >= 4 || !scaleReady[i] || !scaleCalibrated[i]) return false;
  if (!scales[i].wait_ready_timeout(1200)) return false;
  grams = scales[i].get_units(5);
  return isfinite(grams);
}

void initializeWeightSensors() {
  loadWeightSettings();
  for (byte i = 0; i < 4; i++) {
    scales[i].begin(HX711_DOUT_PINS[i], HX711_SCK_PINS[i]);
    if (!scales[i].wait_ready_timeout(1500)) {
      scaleReady[i] = false;
      continue;
    }
    scaleReady[i] = true;
    scales[i].set_scale(scaleFactor[i]);
    scales[i].set_offset(scaleOffset[i]);
  }
}

// ==================================================
// SET THE BOX CLOCK (from the app)
// ==================================================

void setRtcClock(
  uint16_t y, byte mo, byte d,
  byte h, byte mi, byte sec
) {

  if (rtc.GetIsWriteProtected()) {
    rtc.SetIsWriteProtected(false);
  }

  rtc.SetDateTime(RtcDateTime(y, mo, d, h, mi, sec));

  if (!rtc.GetIsRunning()) {
    rtc.SetIsRunning(true);
  }

  // A manual clock change resets the elapsed-time baseline only
  // for pending doses that have not already been logged as missed.
  // This prevents a clock correction from creating a duplicate miss.
  uint32_t nowEpoch = rtcEpoch();

  for (byte i = 0; i < 4; i++) {
    if (pending[i] && !missedLogged[i]) {
      dueEpoch[i] = nowEpoch;
      savePendingDoseState(i);
    }
  }

  displayNeedsUpdate = true;
}

// ==================================================
// EEPROM SETTINGS
// ==================================================

void saveSettings() {

  EEPROM.update(EEPROM_MAGIC_ADDRESS, EEPROM_MAGIC);
  EEPROM.update(EEPROM_COUNT_ADDRESS, doseCount);

  for (byte i = 0; i < 4; i++) {

    EEPROM.update(
      EEPROM_SETTINGS_ADDRESS + i * 2,
      doseHour[i]
    );

    EEPROM.update(
      EEPROM_SETTINGS_ADDRESS + i * 2 + 1,
      doseMinute[i]
    );
  }

  settingsChanged = false;
}

void loadSettings() {

  if (EEPROM.read(EEPROM_MAGIC_ADDRESS) != EEPROM_MAGIC) {

    doseCount = 4;

    for (byte i = 0; i < 4; i++) {
      doseHour[i] = DEFAULT_HOURS[i];
      doseMinute[i] = 0;
    }

    saveSettings();
    return;
  }

  byte storedCount = EEPROM.read(EEPROM_COUNT_ADDRESS);

  if (storedCount >= 1 && storedCount <= 4) {
    doseCount = storedCount;
  } else {
    doseCount = 4;
  }

  for (byte i = 0; i < 4; i++) {

    byte h = EEPROM.read(
      EEPROM_SETTINGS_ADDRESS + i * 2
    );

    byte m = EEPROM.read(
      EEPROM_SETTINGS_ADDRESS + i * 2 + 1
    );

    if (h <= 23 && m <= 59) {

      doseHour[i] = h;
      doseMinute[i] = m;

    } else {

      doseHour[i] = DEFAULT_HOURS[i];
      doseMinute[i] = 0;
    }
  }
}

// ==================================================
// EVENT LOG
// ==================================================

void initLogIfNeeded() {

  if (EEPROM.read(LOG_MAGIC_ADDR) != LOG_MAGIC ||
      EEPROM.read(LOG_MAGIC_ADDR + 1) !=
          (byte)~LOG_MAGIC) {

    EEPROM.update(LOG_MAGIC_ADDR, LOG_MAGIC);

    EEPROM.update(
      LOG_MAGIC_ADDR + 1,
      (byte)~LOG_MAGIC
    );

    EEPROM.update(LOG_NEXT_ADDR, 0);

    for (byte i = 0; i < LOG_CAPACITY; i++) {

      int a = LOG_START_ADDR +
              (int)i * LOG_RECORD_SIZE;

      for (byte j = 0; j < LOG_RECORD_SIZE; j++) {
        EEPROM.update(a + j, 0);
      }
    }
  }

  if (EEPROM.read(LOG_NEXT_ADDR) >= LOG_CAPACITY) {
    EEPROM.update(LOG_NEXT_ADDR, 0);
  }
}

void writeLogEvent(
  byte doseIndex,
  byte eventType,
  uint32_t epoch
) {

  initLogIfNeeded();

  byte slot = EEPROM.read(LOG_NEXT_ADDR);

  int a = LOG_START_ADDR +
          (int)slot * LOG_RECORD_SIZE;

  EEPROM.update(a + 0, (byte)(epoch & 0xFF));
  EEPROM.update(a + 1, (byte)((epoch >> 8) & 0xFF));
  EEPROM.update(a + 2, (byte)((epoch >> 16) & 0xFF));
  EEPROM.update(a + 3, (byte)((epoch >> 24) & 0xFF));

  EEPROM.update(a + 4, doseIndex + 1);
  EEPROM.update(a + 5, eventType);
  EEPROM.update(a + 6, LOG_MAGIC);
  EEPROM.update(a + 7, (byte)~LOG_MAGIC);

  slot = (slot + 1) % LOG_CAPACITY;

  EEPROM.update(LOG_NEXT_ADDR, slot);
}

bool readLogEvent(
  byte slot,
  uint32_t &epoch,
  byte &doseNo,
  byte &eventType
) {

  if (slot >= LOG_CAPACITY) return false;

  int a = LOG_START_ADDR +
          (int)slot * LOG_RECORD_SIZE;

  if (EEPROM.read(a + 6) != LOG_MAGIC ||
      EEPROM.read(a + 7) != (byte)~LOG_MAGIC) {
    return false;
  }

  epoch = (uint32_t)EEPROM.read(a + 0)
        | ((uint32_t)EEPROM.read(a + 1) << 8)
        | ((uint32_t)EEPROM.read(a + 2) << 16)
        | ((uint32_t)EEPROM.read(a + 3) << 24);

  doseNo = EEPROM.read(a + 4);
  eventType = EEPROM.read(a + 5);

  return doseNo >= 1 && doseNo <= 4 &&
         (eventType == EVENT_TAKEN ||
          eventType == EVENT_MISSED);
}

void sendHistory() {

  uint32_t nowEpoch = rtcEpoch();

  uint32_t weekAgo =
      nowEpoch > 7UL * 86400UL
      ? nowEpoch - 7UL * 86400UL
      : 0;

  uint32_t epochs[LOG_CAPACITY];
  byte doses[LOG_CAPACITY];
  byte types[LOG_CAPACITY];
  byte count = 0;

  // Read valid records first.
  for (byte s = 0; s < LOG_CAPACITY; s++) {
    uint32_t ep;
    byte doseNo;
    byte eventType;

    if (readLogEvent(s, ep, doseNo, eventType) &&
        ep >= weekAgo && ep <= nowEpoch) {
      epochs[count] = ep;
      doses[count] = doseNo;
      types[count] = eventType;
      count++;
    }
  }

  // Sort oldest-to-newest by timestamp.
  for (byte i = 1; i < count; i++) {
    uint32_t keyEpoch = epochs[i];
    byte keyDose = doses[i];
    byte keyType = types[i];
    int j = (int)i - 1;

    while (j >= 0 && epochs[j] > keyEpoch) {
      epochs[j + 1] = epochs[j];
      doses[j + 1] = doses[j];
      types[j + 1] = types[j];
      j--;
    }

    epochs[j + 1] = keyEpoch;
    doses[j + 1] = keyDose;
    types[j + 1] = keyType;
  }

  BT.println(F("HISTORY_BEGIN"));

  for (byte i = 0; i < count; i++) {
    RtcDateTime dt = epochToRtcDateTime(epochs[i]);

    BT.print(F("HISTORY,"));
    BT.print(doses[i]);
    BT.print(',');

    BT.print(
      types[i] == EVENT_TAKEN
      ? F("TAKEN") : F("MISSED")
    );

    BT.print(',');

    BT.print(dt.Year());
    BT.print('-');

    if (dt.Month() < 10) BT.print('0');
    BT.print(dt.Month());

    BT.print('-');

    if (dt.Day() < 10) BT.print('0');
    BT.print(dt.Day());

    BT.print(',');

    if (dt.Hour() < 10) BT.print('0');
    BT.print(dt.Hour());

    BT.print(':');

    if (dt.Minute() < 10) BT.print('0');
    BT.print(dt.Minute());

    BT.print(',');
    BT.println((unsigned long)epochs[i]);
  }

  BT.println(F("HISTORY_END"));
}

// ==================================================
// LCD HELPERS
// ==================================================

void printTwoDigits(byte value) {

  if (value < 10) lcd.print('0');

  lcd.print(value);
}

void clearLine(byte row) {

  lcd.setCursor(0, row);
  lcd.print(F("                "));
  lcd.setCursor(0, row);
}

bool anyPendingDose() {

  for (byte i = 0; i < 4; i++) {
    if (pending[i]) return true;
  }

  return false;
}

byte firstPendingDose() {

  for (byte i = 0; i < 4; i++) {
    if (pending[i]) return i;
  }

  return 4;
}

// ==================================================
// BLUETOOTH STATUS
// ==================================================

void btTwoDigits(byte value) {

  if (value < 10) BT.print('0');

  BT.print(value);
}

void btPrintStatus() {

  byte pendingMask = 0;
  byte servoMask = 0;

  for (byte i = 0; i < 4; i++) {

    if (pending[i]) pendingMask |= (1 << i);
    if (servoOpen[i]) servoMask |= (1 << i);
  }

  BT.print(F("STATUS,"));
  BT.print(doseCount);
  BT.print(',');
  BT.print(pendingMask);
  BT.print(',');
  BT.print(servoMask);

  // Send all four time pairs to preserve
  // compatibility with the existing app protocol.
  // doseCount tells the app how many are active.

  for (byte i = 0; i < 4; i++) {

    BT.print(',');
    BT.print(doseHour[i]);

    BT.print(',');
    BT.print(doseMinute[i]);
  }

  // Box clock as the last field:
  // yyyy-mm-dd hh:mm:ss
  // (older app versions simply ignore it)

  RtcDateTime t = rtc.GetDateTime();

  BT.print(',');
  BT.print(t.Year());
  BT.print('-');
  btTwoDigits(t.Month());
  BT.print('-');
  btTwoDigits(t.Day());
  BT.print(' ');
  btTwoDigits(t.Hour());
  BT.print(':');
  btTwoDigits(t.Minute());
  BT.print(':');
  btTwoDigits(t.Second());

  BT.println();
}

void btEvent(
  const __FlashStringHelper *name,
  byte i
) {

  BT.print(F("EVENT,"));
  BT.print(name);
  BT.print(',');
  BT.println(i + 1);
}

// ==================================================
// SERVO CONTROL
// Attach only while moving, then detach the signal.
// ==================================================

void moveServo(byte i, byte angle) {
  if (i >= 4) return;

  if (!servos[i].attached()) {
    servos[i].attach(SERVO_PINS[i]);
  }

  servos[i].write(angle);
  servoDetachPending[i] = true;
  servoDetachAt[i] = millis() + SERVO_MOVE_TIME_MS;
}

void serviceServoDetach() {
  unsigned long nowMs = millis();

  for (byte i = 0; i < 4; i++) {
    if (servoDetachPending[i] &&
        (long)(nowMs - servoDetachAt[i]) >= 0) {
      servos[i].detach();
      servoDetachPending[i] = false;
    }
  }
}

// ==================================================
// AUDIO / DFPLAYER
// ==================================================

bool audioEnqueue(byte type, byte doseIndex, unsigned long delayMs = 0) {
  if (!audioReady) return false;
  if (audioQueueCount >= AUDIO_QUEUE_SIZE) return false;

  audioQueue[audioQueueTail].type = type;
  audioQueue[audioQueueTail].doseIndex = doseIndex;
  audioQueue[audioQueueTail].startAt = millis() + delayMs;
  audioQueueTail = (audioQueueTail + 1) % AUDIO_QUEUE_SIZE;
  audioQueueCount++;
  return true;
}

void audioCancelQueuedDue(byte doseIndex) {
  if (audioQueueCount == 0) return;

  AudioEvent kept[AUDIO_QUEUE_SIZE];
  byte keptCount = 0;

  for (byte n = 0; n < audioQueueCount; n++) {
    byte pos = (audioQueueHead + n) % AUDIO_QUEUE_SIZE;
    AudioEvent e = audioQueue[pos];

    if (!(e.type == AUDIO_DOSE_DUE && e.doseIndex == doseIndex)) {
      kept[keptCount++] = e;
    }
  }

  audioQueueHead = 0;
  audioQueueTail = keptCount % AUDIO_QUEUE_SIZE;
  audioQueueCount = keptCount;

  for (byte n = 0; n < keptCount; n++) {
    audioQueue[n] = kept[n];
  }
}

byte audioTrackForStage() {
  if (audioCurrentType == AUDIO_STARTUP) {
    return (audioStage == 0) ? 1 : 0;
  }

  if (audioCurrentType == AUDIO_DOSE_DUE) {
    // 0002: حان موعد الدواء
    // 0003: مريض رقم
    // 0004-0007: patient numbers 1-4
    // 0008: جرعة رقم
    // 0009-0012: dose numbers 1-4
    // 0013: من فضلك خذ جرعتك الآن
    switch (audioStage) {
      case 0: return 2;
      case 1: return 3;
      case 2: return 3 + audioCurrentDose + 1; // 0004-0007
      case 3: return 8;
      case 4: return 8 + audioCurrentDose + 1; // 0009-0012
      case 5: return 13;
      default: return 0;
    }
  }

  if (audioCurrentType == AUDIO_DOSE_TAKEN) {
    return (audioStage == 0) ? 14 : 0;
  }

  if (audioCurrentType == AUDIO_DOSE_MISSED) {
    return (audioStage == 0) ? 15 : 0;
  }

  return 0;
}

void audioStartCurrentTrack() {
  byte track = audioTrackForStage();

  if (track == 0) {
    audioSequenceActive = false;
    audioTrackActive = false;
    audioGapActive = false;
    return;
  }

  mp3.playMp3Folder(track);
  audioTrackActive = true;
  audioGapActive = false;
  audioTrackStartedAt = millis();
}

void audioService() {
  if (!audioReady) return;

  if (audioTrackActive) {
    bool finished = false;

    if (mp3.available()) {
      uint8_t type = mp3.readType();
      int value = mp3.read();
      (void)value;
      if (type == DFPlayerPlayFinished) finished = true;
    }

    // Safety timeout in case the module does not report completion.
    if (finished ||
        millis() - audioTrackStartedAt >= AUDIO_TRACK_FAILSAFE_MS) {
      audioTrackActive = false;
      audioStage++;
      audioGapActive = true;
      audioGapStartedAt = millis();
    }
    return;
  }

  if (audioGapActive) {
    if (millis() - audioGapStartedAt >= AUDIO_GAP_MS) {
      audioGapActive = false;
      audioStartCurrentTrack();
    }
    return;
  }

  if (audioSequenceActive) {
    audioStartCurrentTrack();
    return;
  }

  if (audioQueueCount == 0) return;

  AudioEvent next = audioQueue[audioQueueHead];
  if ((long)(millis() - next.startAt) < 0) return;

  audioQueueHead = (audioQueueHead + 1) % AUDIO_QUEUE_SIZE;
  audioQueueCount--;

  audioCurrentType = next.type;
  audioCurrentDose = next.doseIndex;
  audioStage = 0;
  audioSequenceActive = true;
  audioStartCurrentTrack();
}

// ==================================================
// DOSE OPERATIONS
// ==================================================

void openServo(byte i, uint32_t scheduledEpoch = 0) {
  if (i >= doseCount || pending[i]) return;

  idleWeightValid[i] = false;
  pending[i] = true;
  servoOpen[i] = true;
  dueEpoch[i] = (scheduledEpoch > 0) ? scheduledEpoch : rtcEpoch();
  missedLogged[i] = false;

  // Capture the drawer weight immediately before opening.
  // A valid calibrated sensor is required for a removal comparison.
  float beforeGrams = 0;
  weightBeforeValid[i] = readWeightGrams(i, beforeGrams);
  if (weightBeforeValid[i]) {
    weightBeforeOpen[i] = beforeGrams;
  }
  saveWeightBaseline(i);

  // Persist the pending dose before moving the mechanism.
  savePendingDoseState(i);

  moveServo(i, OPEN_ANGLE);

  digitalWrite(DOSE_LED_PINS[i], HIGH);
  displayNeedsUpdate = true;

  btEvent(F("DUE"), i);
  btPrintStatus();

  // Wait 10 seconds after the dose becomes due, then announce it.
  audioEnqueue(AUDIO_DOSE_DUE, i, 10000UL);
}

void closeServo(byte i) {
  if (i >= 4) return;

  moveServo(i, CLOSED_ANGLE);
  servoOpen[i] = false;
}

void confirmDose(byte i) {
  if (i >= 4 || !pending[i]) return;

  // Read the drawer while it is still open, before the servo closes it.
  float afterGrams = 0;
  if (!scaleCalibrated[i]) {
    BT.print(F("WEIGHT,")); BT.print(i + 1); BT.println(F(",UNCALIBRATED"));
  } else if (!weightBeforeValid[i]) {
    BT.print(F("WEIGHT,")); BT.print(i + 1); BT.println(F(",NO_BASELINE"));
  } else if (!readWeightGrams(i, afterGrams)) {
    BT.print(F("WEIGHT,")); BT.print(i + 1); BT.println(F(",READ_ERROR"));
  } else {
    float removedGrams = weightBeforeOpen[i] - afterGrams;
    if (removedGrams < 0) removedGrams = 0;
    BT.print(F("WEIGHT,"));
    BT.print(i + 1);
    BT.print(F(",REMOVED_G,"));
    BT.print(removedGrams, 1);
    BT.print(F(",RESULT,"));
    BT.println(removedGrams >= weightThresholdG ? F("REMOVED") : F("NOT_REMOVED"));
  }

  audioCancelQueuedDue(i);
  audioEnqueue(AUDIO_DOSE_TAKEN, i);

  idleWeightValid[i] = false;
  pending[i] = false;
  missedLogged[i] = false;
  dueEpoch[i] = 0;

  // Persist confirmation immediately.
  savePendingDoseState(i);
  weightBeforeValid[i] = false;
  saveWeightBaseline(i);

  closeServo(i);
  digitalWrite(DOSE_LED_PINS[i], LOW);

  writeLogEvent(i, EVENT_TAKEN, rtcEpoch());

  displayNeedsUpdate = true;

  btEvent(F("TAKEN"), i);
  btPrintStatus();
}

void markOverdueMissed() {
  uint32_t nowEpoch = rtcEpoch();

  for (byte i = 0; i < 4; i++) {
    if (pending[i] &&
        !missedLogged[i] &&
        dueEpoch[i] > 0 &&
        nowEpoch >= dueEpoch[i] &&
        nowEpoch - dueEpoch[i] >= MISSED_AFTER_SECONDS) {

      // Record the exact one-hour deadline, even if power
      // was off and the device notices the miss later.
      uint32_t missedAt = dueEpoch[i] + MISSED_AFTER_SECONDS;
      writeLogEvent(i, EVENT_MISSED, missedAt);

      missedLogged[i] = true;
      savePendingDoseState(i);

      btEvent(F("MISSED"), i);
      audioEnqueue(AUDIO_DOSE_MISSED, i);

      // Keep the dose pending and the alarm active until confirmed.
    }
  }
}

// ==================================================
// BATTERY REPORT
// ==================================================

void btPrintBattery() {
  if (BATTERY_PIN < 0) return;

  long sum = 0;
  for (byte n = 0; n < 8; n++) sum += analogRead(BATTERY_PIN);

  float volts = (sum / 8.0f) * 5.0f / 1023.0f * BATTERY_DIVIDER_RATIO;
  float pct = (volts - BATTERY_EMPTY_V) * 100.0f / (BATTERY_FULL_V - BATTERY_EMPTY_V);

  if (pct < 0) pct = 0;
  if (pct > 100) pct = 100;

  BT.print(F("BATTERY,"));
  BT.print((int)(pct + 0.5f));
  BT.print(',');
  BT.println((int)(volts * 1000.0f));
}

void serviceBattery() {
  if (BATTERY_PIN < 0) return;
  if (lastBatterySend != 0 && millis() - lastBatterySend < BATTERY_INTERVAL_MS) return;

  lastBatterySend = millis();
  if (lastBatterySend == 0) lastBatterySend = 1;

  btPrintBattery();
}

// ==================================================
// UNEXPECTED REMOVAL CHECK (one drawer per call, never blocks long)
// ==================================================

void checkUnexpectedRemoval() {
  if (millis() - lastTamperCheck < TAMPER_CHECK_INTERVAL_MS) return;
  lastTamperCheck = millis();

  byte i = tamperNext;
  tamperNext = (tamperNext + 1) % 4;

  // Only watch a closed, idle, calibrated drawer.
  if (pending[i] || servoOpen[i] || servoDetachPending[i] ||
      !scaleReady[i] || !scaleCalibrated[i]) {
    idleWeightValid[i] = false;
    return;
  }

  if (!scales[i].is_ready()) return;

  float grams = scales[i].get_units(2);
  if (!isfinite(grams)) return;

  if (!idleWeightValid[i]) {
    idleWeight[i] = grams;
    idleWeightValid[i] = true;
    return;
  }

  float dropped = idleWeight[i] - grams;
  idleWeight[i] = grams; // also follows refills

  if (dropped >= weightThresholdG) {
    btEvent(F("TAMPER"), i);
  }
}

// ==================================================
// BLUETOOTH COMMANDS
// ==================================================

void processBTCommand(char *line) {

  while (*line == ' ' || *line == '\t') {
    line++;
  }

  if (!strcmp(line, "STATUS?") ||
      !strcmp(line, "STATUS")) {

    btPrintStatus();
    return;
  }

  if (!strcmp(line, "BATTERY?")) {

    if (BATTERY_PIN < 0) BT.println(F("ERR,NO_BATTERY_SENSOR"));
    else btPrintBattery();
    return;
  }

  if (!strcmp(line, "HISTORY?")) {

    sendHistory();
    return;
  }

  if (!strcmp(line, "HELP")) {

    BT.println(F("STATUS?"));
    BT.println(F("HISTORY?"));
    BT.println(F("SETCOUNT,n"));
    BT.println(F("SETTIME,index,hour,minute"));
    BT.println(F("SETIN,index,minutes  (0 = cancel)"));
    BT.println(F("CONFIRM,index"));
    BT.println(F("SETRTC,yyyy,mm,dd,hh,mi,ss"));
    BT.println(F("CALZERO,index  (empty drawer)") );
    BT.println(F("CALWEIGHT,index,grams  (known weight)") );
    BT.println(F("SETTHRESHOLD,grams"));
    BT.println(F("BATTERY?"));

    return;
  }

  int a, b, c;

  // Set dose count

  if (sscanf(line, "SETCOUNT,%d", &a) == 1) {

    if (a >= 1 && a <= 4) {

      doseCount = (byte)a;

      saveSettings();

      displayNeedsUpdate = true;

      BT.println(F("OK,SETCOUNT"));
      btPrintStatus();

    } else {

      BT.println(F("ERR,COUNT_RANGE"));
    }

    return;
  }

  // One-shot dose after N minutes (every-X-hours mode, sent by the app)

  if (sscanf(line, "SETIN,%d,%d", &a, &b) == 2) {

    if (a >= 1 && a <= 4 && b >= 0 && b <= 1440) {

      if (b == 0) {
        nextInEpoch[a - 1] = 0;
      } else {
        nextInEpoch[a - 1] = rtcEpoch() + (uint32_t)b * 60UL;
      }

      BT.println(F("OK,SETIN"));

    } else {

      BT.println(F("ERR,IN_RANGE"));
    }

    return;
  }

  // Set dose time

  if (sscanf(
        line,
        "SETTIME,%d,%d,%d",
        &a, &b, &c
      ) == 3) {

    if (a >= 1 && a <= 4 &&
        b >= 0 && b <= 23 &&
        c >= 0 && c <= 59) {

      doseHour[a - 1] = (byte)b;
      doseMinute[a - 1] = (byte)c;

      saveSettings();

      displayNeedsUpdate = true;

      BT.println(F("OK,SETTIME"));
      btPrintStatus();

    } else {

      BT.println(F("ERR,TIME_RANGE"));
    }

    return;
  }

  // Set the box clock

  {
    int y, mo, d, h, mi, sec;

    if (sscanf(
          line,
          "SETRTC,%d,%d,%d,%d,%d,%d",
          &y, &mo, &d, &h, &mi, &sec
        ) == 6) {

      if (y >= 2024 && y <= 2099 &&
          mo >= 1 && mo <= 12 &&
          d >= 1 && d <= daysInMonthOf(y, mo) &&
          h >= 0 && h <= 23 &&
          mi >= 0 && mi <= 59 &&
          sec >= 0 && sec <= 59) {

        setRtcClock(y, mo, d, h, mi, sec);

        BT.println(F("OK,SETRTC"));
        btPrintStatus();

      } else {

        BT.println(F("ERR,RTC_RANGE"));
      }

      return;
    }
  }

  // Zero calibration: remove all medicine from this drawer first.
  if (sscanf(line, "CALZERO,%d", &a) == 1) {
    if (a < 1 || a > 4 || !scaleReady[a - 1]) {
      BT.println(F("ERR,SENSOR_NOT_READY"));
    } else {
      byte i = (byte)(a - 1);
      if (!scales[i].wait_ready_timeout(1200)) {
        BT.println(F("ERR,SENSOR_TIMEOUT"));
      } else {
        scales[i].tare(10);
        scaleOffset[i] = scales[i].get_offset();
        scaleCalibrated[i] = false;
        saveWeightCalibration(i);
        BT.println(F("OK,CALZERO;NOW_SEND_CALWEIGHT"));
      }
    }
    return;
  }

  // Place the stated known mass on the empty-tared platform.
  if (sscanf(line, "CALWEIGHT,%d,%d", &a, &b) == 2) {
    if (a < 1 || a > 4 || b < 10 || b > 900 || !scaleReady[a - 1]) {
      BT.println(F("ERR,CALWEIGHT_RANGE_OR_SENSOR"));
    } else {
      byte i = (byte)(a - 1);
      if (!scales[i].wait_ready_timeout(1200)) {
        BT.println(F("ERR,SENSOR_TIMEOUT"));
      } else {
        scales[i].set_offset(scaleOffset[i]);
        long raw = scales[i].get_value(10);
        if (raw == 0) {
          BT.println(F("ERR,NO_LOAD_SIGNAL"));
        } else {
          scaleFactor[i] = (float)raw / (float)b;
          scales[i].set_scale(scaleFactor[i]);
          scaleCalibrated[i] = true;
          saveWeightCalibration(i);
          BT.print(F("OK,CALIBRATED,")); BT.print(i + 1);
          BT.print(','); BT.println(scaleFactor[i], 6);
        }
      }
    }
    return;
  }

  if (sscanf(line, "SETTHRESHOLD,%d", &a) == 1) {
    if (a < 1 || a > 100) {
      BT.println(F("ERR,THRESHOLD_RANGE_1_TO_100"));
    } else {
      weightThresholdG = (float)a;
      EEPROM.put(WEIGHT_THRESHOLD_ADDR, weightThresholdG);
      BT.println(F("OK,SETTHRESHOLD"));
    }
    return;
  }

  // Confirm dose

  if (sscanf(line, "CONFIRM,%d", &a) == 1) {

    if (a >= 1 && a <= 4) {

      if (pending[a - 1]) {

        confirmDose(a - 1);

        BT.println(F("OK,CONFIRM"));

      } else {

        BT.println(F("ERR,NOT_PENDING"));
      }

      btPrintStatus();

    } else {

      BT.println(F("ERR,BOX_RANGE"));
    }

    return;
  }

  BT.println(F("ERR,UNKNOWN_COMMAND"));
}

void pollBluetooth() {

  while (BT.available() > 0) {

    char ch = (char)BT.read();

    if (ch == '\r') continue;

    if (ch == '\n') {

      btLine[btLineLength] = '\0';

      if (btLineLength > 0) {
        processBTCommand(btLine);
      }

      btLineLength = 0;

    } else if (btLineLength < sizeof(btLine) - 1) {

      btLine[btLineLength++] = ch;

    } else {

      btLineLength = 0;

      BT.println(F("ERR,LINE_TOO_LONG"));
    }
  }

  if (millis() - lastBTStatus >=
      BT_STATUS_INTERVAL_MS) {

    lastBTStatus = millis();

    btPrintStatus();
  }
}

// ==================================================
// BUTTON DEBOUNCE
// ==================================================

bool pressed(byte index, byte pin) {

  bool reading = digitalRead(pin);

  if (reading != lastReading[index]) {

    lastReading[index] = reading;
    lastChange[index] = millis();
  }

  if (millis() - lastChange[index] >= DEBOUNCE_MS) {

    if (reading != stableState[index]) {

      stableState[index] = reading;

      if (stableState[index] == LOW) {
        return true;
      }
    }
  }

  return false;
}

// ==================================================
// SCHEDULE CHECK
// Only selected doses are scheduled.
// ==================================================

bool doseHasEventOnDate(byte doseNo, uint32_t todayStart, uint32_t tomorrowStart) {
  for (byte slot = 0; slot < LOG_CAPACITY; slot++) {
    uint32_t ep;
    byte loggedDose;
    byte eventType;

    if (readLogEvent(slot, ep, loggedDose, eventType) &&
        loggedDose == doseNo &&
        ep >= todayStart &&
        ep < tomorrowStart) {
      return true;
    }
  }

  return false;
}

void checkDoseTimes(const RtcDateTime &now) {
  uint32_t nowEpoch = rtcEpoch();
  uint32_t todayStart = nowEpoch -
      ((uint32_t)now.Hour() * 3600UL +
       (uint32_t)now.Minute() * 60UL +
       now.Second());
  uint32_t tomorrowStart = todayStart + 86400UL;

  // One-shot doses requested by the app ("every X hours" mode)
  for (byte i = 0; i < doseCount; i++) {
    if (nextInEpoch[i] != 0 && !pending[i] && nowEpoch >= nextInEpoch[i]) {
      uint32_t due = nextInEpoch[i];
      nextInEpoch[i] = 0;
      openServo(i, due);
    }
  }

  for (byte i = 0; i < doseCount; i++) {
    if (pending[i]) continue;

    uint32_t scheduledEpoch = todayStart +
        (uint32_t)doseHour[i] * 3600UL +
        (uint32_t)doseMinute[i] * 60UL;

    // Trigger at the scheduled minute or catch up after a restart
    // if the scheduled time passed while the box was powered off.
    if (nowEpoch < scheduledEpoch) continue;

    bool alreadyTriggered =
      lastTriggerDay[i] == now.Day() &&
      lastTriggerMonth[i] == now.Month() &&
      lastTriggerYear[i] == now.Year();

    if (alreadyTriggered) continue;

    // A TAKEN or MISSED event today means this dose was already
    // handled today, including before the most recent restart.
    if (doseHasEventOnDate(i + 1, todayStart, tomorrowStart)) {
      lastTriggerDay[i] = now.Day();
      lastTriggerMonth[i] = now.Month();
      lastTriggerYear[i] = now.Year();
      continue;
    }

    lastTriggerDay[i] = now.Day();
    lastTriggerMonth[i] = now.Month();
    lastTriggerYear[i] = now.Year();

    // Keep the original scheduled time, not the reboot time.
    // Thus a dose already more than one hour late is marked missed
    // immediately after recovery, rather than one hour after reboot.
    openServo(i, scheduledEpoch);
  }
}

// ==================================================
// SETTINGS
// ==================================================

void enterSettings() {

  settingsMode = true;
  settingsField = 0;

  displayNeedsUpdate = true;
}

void exitSettings() {

  if (settingsChanged) {
    saveSettings();
  }

  settingsMode = false;

  displayNeedsUpdate = true;
  showingMedicineMessage = false;

  lastMessageCycle = millis();
  lastDisplayMode = 255;

  btPrintStatus();
}

void changeSetting(int direction) {

  // Field 0 = number of doses

  if (settingsField == 0) {

    int count = (int)doseCount + direction;

    if (count < 1) count = 4;
    if (count > 4) count = 1;

    doseCount = (byte)count;

    // Do not delete pending doses when
    // the selected count is reduced.
    // They can still be confirmed.

  } else {

    byte i = (settingsField - 1) / 2;

    // Do not edit inactive dose times
    if (i >= doseCount) return;

    if ((settingsField % 2) == 1) {

      int h = (int)doseHour[i] + direction;

      if (h < 0) h = 23;
      if (h > 23) h = 0;

      doseHour[i] = (byte)h;

    } else {

      int m = (int)doseMinute[i] + direction;

      if (m < 0) m = 59;
      if (m > 59) m = 0;

      doseMinute[i] = (byte)m;
    }
  }

  settingsChanged = true;
  displayNeedsUpdate = true;
}

// ==================================================
// SETTINGS DISPLAY
// ==================================================

void showSettingsScreen() {

  clearLine(0);
  clearLine(1);

  if (settingsField == 0) {

    lcd.setCursor(0, 0);
    lcd.print(F("Dose count: "));
    lcd.print(doseCount);

    lcd.setCursor(0, 1);
    lcd.print(F("B2+ B3- B4>"));

    return;
  }

  byte i = (settingsField - 1) / 2;

  if (i >= doseCount) {
    settingsField = doseCount * 2;
    i = (settingsField - 1) / 2;
  }

  lcd.setCursor(0, 0);

  lcd.print(F("Dose "));
  lcd.print(i + 1);

  lcd.print(
    (settingsField % 2) == 1
    ? F(" hour")
    : F(" minute")
  );

  lcd.setCursor(0, 1);

  printTwoDigits(doseHour[i]);

  lcd.print(':');

  printTwoDigits(doseMinute[i]);

  lcd.print(F(" B2+ B3-"));
}

// ==================================================
// SETTINGS BUTTONS
// ==================================================

void handleSettingsButtons() {

  byte maxField = doseCount * 2;

  // B1: Previous

  if (pressed(0, BUTTON_PINS[0])) {

    settingsField =
      (settingsField == 0)
      ? maxField
      : settingsField - 1;

    displayNeedsUpdate = true;
  }

  // B2: Increase

  if (pressed(1, BUTTON_PINS[1])) {

    changeSetting(1);
  }

  // B3: Decrease

  if (pressed(2, BUTTON_PINS[2])) {

    changeSetting(-1);
  }

  // B4: Next / Save

  if (pressed(3, BUTTON_PINS[3])) {

    if (settingsField >= doseCount * 2) {

      exitSettings();

    } else {

      settingsField++;

      displayNeedsUpdate = true;
    }
  }
}

// ==================================================
// LCD DISPLAY
// ==================================================

void showClock(const RtcDateTime &now) {

  clearLine(0);

  lcd.print(F("Time "));

  printTwoDigits(now.Hour());

  lcd.print(':');

  printTwoDigits(now.Minute());

  lcd.print(':');

  printTwoDigits(now.Second());

  clearLine(1);

  lcd.print(F("Date "));

  printTwoDigits(now.Day());

  lcd.print('/');

  printTwoDigits(now.Month());

  lcd.print('/');

  lcd.print(now.Year());
}

void showPendingDose() {
  byte i = firstPendingDose();
  if (i >= 4) return;

  clearLine(0);
  lcd.print(F("DOSE "));
  lcd.print(i + 1);
  lcd.print(F(" PENDING"));

  clearLine(1);
  lcd.print(F("Press button "));
  lcd.print(i + 1);
}

void updateDisplay(const RtcDateTime &now) {

  if (settingsMode) {

    if (displayNeedsUpdate) {

      lcd.clear();

      showSettingsScreen();

      displayNeedsUpdate = false;
    }

    return;
  }

  if (anyPendingDose()) {

    if (displayNeedsUpdate ||
        lastDisplayMode != 2) {

      lcd.clear();

      showPendingDose();

      lastDisplayMode = 2;

      displayNeedsUpdate = false;
    }

    return;
  }

  unsigned long t = millis();

  if (showingMedicineMessage) {

    if (t - messageStartedAt <
        MESSAGE_DURATION_MS) {

      return;
    }

    showingMedicineMessage = false;

    lastClockRefresh = 0;
    lastDisplayMode = 255;
  }

  if (t - lastMessageCycle >=
      MESSAGE_INTERVAL_MS) {

    showingMedicineMessage = true;

    messageStartedAt = t;
    lastMessageCycle = t;

    lcd.clear();

    lcd.setCursor(0, 0);

    lcd.print(F("  Medicine Box  "));

    lastDisplayMode = 1;

    return;
  }

  if (t - lastClockRefresh >= 500 ||
      lastDisplayMode != 0 ||
      displayNeedsUpdate) {

    lastClockRefresh = t;

    if (lastDisplayMode != 0) {
      lcd.clear();
    }

    showClock(now);

    lastDisplayMode = 0;

    displayNeedsUpdate = false;
  }
}

// ==================================================
// ALARM AND STATUS LEDS
// ==================================================

void updateAlarm() {

  bool alarmNeeded = anyPendingDose();

  digitalWrite(
    STATUS_LED_PINS[0],
    alarmNeeded ? HIGH : LOW
  );

  digitalWrite(
    STATUS_LED_PINS[1],
    alarmNeeded ? LOW : HIGH
  );

  if (!alarmNeeded) {

    noTone(BUZZER_PIN);

    buzzerState = false;

    return;
  }

  if (millis() - lastBuzzerToggle >=
      BUZZER_INTERVAL_MS) {

    lastBuzzerToggle = millis();

    buzzerState = !buzzerState;

    if (buzzerState) {

      tone(BUZZER_PIN, 2000);

    } else {

      noTone(BUZZER_PIN);
    }
  }
}

// ==================================================
// SETUP
// ==================================================

void setup() {

  BT.begin(BT_BAUD);

  // MP3-TF-16P uses the Mega hardware Serial3 port.
  Serial3.begin(9600);
  delay(500);
  audioReady = mp3.begin(Serial3);
  if (audioReady) {
    mp3.volume(24); // 0-30; this does not change the D10 buzzer.
    mp3.EQ(DFPLAYER_EQ_NORMAL);
  }

  Wire.begin();

  lcd.init();
  lcd.backlight();
  lcd.clear();

  for (byte i = 0; i < 4; i++) {

    pinMode(BUTTON_PINS[i], INPUT_PULLUP);

    pinMode(DOSE_LED_PINS[i], OUTPUT);

    digitalWrite(DOSE_LED_PINS[i], LOW);

  }

  pinMode(SETTINGS_BUTTON_PIN, INPUT_PULLUP);

  pinMode(BUZZER_PIN, OUTPUT);

  for (byte i = 0; i < 2; i++) {

    pinMode(STATUS_LED_PINS[i], OUTPUT);

    digitalWrite(STATUS_LED_PINS[i], LOW);
  }

  loadSettings();

  initLogIfNeeded();
  loadPendingDoseStates();
  initializeWeightSensors();

  // DS1302 initialization

  rtc.Begin();

  RtcDateTime compiled(__DATE__, __TIME__);

  if (rtc.GetIsWriteProtected()) {
    rtc.SetIsWriteProtected(false);
  }

  if (!rtc.IsDateTimeValid()) {
    rtc.SetDateTime(compiled);
  }

  if (!rtc.GetIsRunning()) {
    rtc.SetIsRunning(true);
  }

  lastMessageCycle = millis();

  lastClockRefresh = 0;

  displayNeedsUpdate = true;

  // Close each drawer at startup, then detach each servo signal.
  for (byte i = 0; i < 4; i++) {
    moveServo(i, CLOSED_ANGLE);
    delay(150);
  }

  delay(SERVO_MOVE_TIME_MS);

  for (byte i = 0; i < 4; i++) {
    if (servos[i].attached()) servos[i].detach();
    servoDetachPending[i] = false;

    digitalWrite(DOSE_LED_PINS[i], pending[i] ? HIGH : LOW);
  }

  // Pending doses restored from EEPROM remain pending and alarm.
  displayNeedsUpdate = true;

  BT.println(F("MEDICINEBOX,READY"));
  for (byte i = 0; i < 4; i++) {
    BT.print(F("SENSOR,")); BT.print(i + 1); BT.print(',');
    BT.print(scaleReady[i] ? F("READY") : F("NOT_READY")); BT.print(',');
    BT.println(scaleCalibrated[i] ? F("CALIBRATED") : F("NOT_CALIBRATED"));
  }

  btPrintStatus();

  // Startup greeting. Any doses restored as pending are announced
  // after the greeting, with the same 10-second waiting period.
  audioEnqueue(AUDIO_STARTUP, 0, 1000UL);
  for (byte i = 0; i < 4; i++) {
    if (pending[i]) audioEnqueue(AUDIO_DOSE_DUE, i, 11000UL);
  }
}

// ==================================================
// MAIN LOOP
// ==================================================

void loop() {

  pollBluetooth();
  serviceServoDetach();
  audioService();

  RtcDateTime now = rtc.GetDateTime();

  // Settings button

  if (pressed(4, SETTINGS_BUTTON_PIN)) {

    if (settingsMode) {

      exitSettings();

    } else {

      enterSettings();
    }
  }

  // Settings mode

  if (settingsMode) {

    handleSettingsButtons();

    updateAlarm();

    updateDisplay(now);

    return;
  }

  // Confirm buttons
  // All four buttons can confirm an already pending dose,
  // including one that was pending before reducing doseCount.

  for (byte i = 0; i < 4; i++) {

    if (pressed(i, BUTTON_PINS[i])) {

      if (pending[i]) {

        confirmDose(i);

      } else if (i < doseCount) {

        // Button pressed while no dose is due: warn the app (double dose / early dose)
        btEvent(F("EARLY"), i);
      }
    }
  }

  // Restore overdue handling even after a long power interruption.
  markOverdueMissed();

  // Only selected doses are scheduled; overdue schedules are caught up.
  checkDoseTimes(now);

  checkUnexpectedRemoval();
  serviceBattery();

  updateAlarm();

  updateDisplay(now);
}

/* =====================================================================
 * AimaEnhance · ESP32-C3「蓝牙钥匙」面板验证固件  v0.1
 * ---------------------------------------------------------------------
 * 硬件：ESP32-C3 SuperMini + 1.8" ST7735 TFT(128x160, SPI) + 3 微动开关
 *       150mAh 锂电池 + TP4056 充电模块 + 三脚拨动开关
 *
 * 这一版做完了：
 *   - 屏幕：开机页 + 车辆线条简画 + 状态栏 + 三个按钮行
 *   - 三个微动开关：去抖 / 计数 / 屏幕高亮 / 串口打印
 *   - BLE：扫描 AIMA-5E81CA → 连接 → 进 0xFF78 服务 → 订阅全部可通知特征值
 *          → 统计收到多少帧、最后帧的十六进制（**只观察，不发任何命令**）
 *
 * 这一版【故意没做】的：
 *   - 真正的 解锁 / 启动 / 关机 / 开坐桶 命令
 *     原因：车端报文是 AES-ECB 密文，密钥还没拿到、也没确认"同一动作跨会话密文是否相同"。
 *     等手机侧 v0.7.4 抓包给出「动作 → 明文 → 线上密文帧」后，把 sendCmd() 填上即可。
 *
 * 编译环境：Arduino IDE + esp32 core **2.0.17**（3.x 的 BLE API 变了会报错）
 *   开发板：ESP32C3 Dev Module，Flash 4MB，USB CDC On Boot = Enabled
 *   库：Adafruit GFX / Adafruit ST7735 and ST7789 / Adafruit BusIO
 * ===================================================================== */

#include <SPI.h>
#include <Adafruit_GFX.h>
#include <Adafruit_ST7735.h>
#include <BLEDevice.h>
#include <BLEScan.h>
#include <BLEAdvertisedDevice.h>
#include "cnfont.h"

/* ------------------------- 引脚（改这里就能换线） ------------------------- */
#define PIN_SCK       4     // 屏 SCL
#define PIN_MOSI      6     // 屏 SDA
#define PIN_RES       5     // 屏 RES
#define PIN_DC        7     // 屏 DC
#define PIN_CS        10    // 屏 CS
#define PIN_BLK       2     // 屏 BLK（高电平点亮；嫌费电可改接 3V3）

#define PIN_BTN_START 1     // 微动：启动
#define PIN_BTN_OFF   0     // 微动：关机
#define PIN_BTN_SEAT  3     // 微动：打开坐桶

#define TFT_TAB       0     // 0=BLACKTAB 1=GREENTAB 2=REDTAB（颜色/偏移不对就换）

#define TARGET_NAME   "AIMA-XXXXXX"      // 改成自己车的广播名后缀
#define TARGET_MAC    "AA:BB:CC:DD:EE:FF"  // 改成自己车的 BLE MAC
#define SVC_UUID      "0000ff78-0000-1000-8000-00805f9b34fb"   // 私有服务
#define BLINK_MS      600

/* ------------------------------- 颜色 ------------------------------- */
#define C_BG     ST77XX_BLACK
#define C_LINE   0xC618     // 冷灰
#define C_DIM    0x7BEF
#define C_HI     ST77XX_CYAN
#define C_OK     0x07E0     // 绿
#define C_WARN   0xFD20     // 橙
#define C_BAD    0xF800     // 红

Adafruit_ST7735 tft(PIN_CS, PIN_DC, PIN_RES);

/* ------------------------------ 三个按钮 ------------------------------ */
struct Btn {
  uint8_t  pin;
  const char* cn;
  bool     stable;        // 已去抖的电平（HIGH=未按）
  bool     raw;
  uint32_t tChange;
  uint16_t cnt;           // 按下次数
};
Btn gBtn[3] = {
  { PIN_BTN_START, "启动", HIGH, HIGH, 0, 0 },
  { PIN_BTN_OFF,   "关机", HIGH, HIGH, 0, 0 },
  { PIN_BTN_SEAT,  "坐桶", HIGH, HIGH, 0, 0 },
};

/* ============ 全局状态（BLE 任务与界面共用，声明必须放在界面函数之前） ============ */
static volatile int      gState = 0;          // 0未连接 1扫描中 2已连接 3失败 5连接中
static volatile int      gRssi = 0;
static volatile uint32_t gRxFrames = 0;
static volatile int      gNotifyChr = 0;
static char              gLastHex[41] = "----------------";
static char              gAddr[20] = TARGET_MAC;
static SemaphoreHandle_t gMux = NULL;
static BLEClient*        gCli = NULL;

static const int Y_HEAD = 2;
static const int Y_ART  = 12;
static const int Y_ST   = 76;      // 状态行（汉字 16px）
static const int Y_FR   = 94;      // 帧计数行（ASCII 8px）
static const int Y_BTN0 = 104;     // 第一行按钮，每行 16px

/* ============================== 汉字绘制 ============================== */
static int utf8cp(const char* s, int* adv) {
  unsigned char c = (unsigned char)s[0];
  if (c < 0x80) { *adv = 1; return c; }
  if ((c & 0xE0) == 0xC0) { *adv = 2; return ((c & 0x1F) << 6) | (s[1] & 0x3F); }
  if ((c & 0xF0) == 0xE0) {
    *adv = 3;
    return ((c & 0x0F) << 12) | ((s[1] & 0x3F) << 6) | (s[2] & 0x3F);
  }
  *adv = 1;
  return 0;
}

static const uint8_t* cnBmp(uint32_t cp) {
  for (int i = 0; i < CN_TABLE_N; i++) {
    if (CN_TABLE[i].cp == cp) return CN_TABLE[i].bmp;
  }
  return NULL;
}

static int cnWidth(const char* s) {
  int n = 0, i = 0;
  while (s[i]) {
    int adv = 1;
    utf8cp(s + i, &adv);
    i += adv;
    n++;
  }
  return n * 16;
}

static void drawCN(int x, int y, const char* s, uint16_t col) {
  int i = 0;
  while (s[i]) {
    int adv = 1;
    uint32_t cp = utf8cp(s + i, &adv);
    const uint8_t* b = cnBmp(cp);
    if (b) tft.drawBitmap(x, y, b, 16, 16, col);
    x += 16;
    i += adv;
  }
}

/* ============================== 车辆线条简画 ============================== */
static void drawScooter(uint16_t col) {
  // 轮子
  tft.drawCircle(30, 62, 11, col);
  tft.drawCircle(30, 62, 5, col);
  tft.drawCircle(96, 62, 11, col);
  tft.drawCircle(96, 62, 5, col);
  // 踏板
  tft.drawLine(30, 50, 96, 50, col);
  tft.drawLine(34, 50, 30, 56, col);
  tft.drawLine(92, 50, 96, 56, col);
  // 车身
  tft.drawLine(22, 42, 40, 50, col);
  tft.drawLine(72, 42, 80, 50, col);
  tft.drawLine(24, 36, 70, 36, col);          // 座垫
  tft.drawLine(24, 36, 21, 42, col);
  tft.drawLine(70, 36, 72, 42, col);
  tft.drawLine(21, 42, 20, 47, col);
  // 前叉 + 车把
  tft.drawLine(96, 50, 102, 26, col);
  tft.drawLine(102, 26, 104, 21, col);
  tft.drawLine(88, 21, 112, 21, col);
  tft.drawLine(96, 50, 84, 52, col);
  // 大灯 / 尾灯
  tft.fillCircle(109, 29, 3, col);
  tft.fillRect(18, 38, 3, 3, col);
  // 后视镜
  tft.drawLine(88, 21, 84, 15, col);
  tft.drawCircle(83, 13, 3, col);
  // 型号
  tft.setTextSize(1);
  tft.setTextColor(C_HI, C_BG);
  tft.setCursor(4, 13);
  tft.print("AIMA S360");
}

/* ============================== 界面 ============================== */
/* 状态号：0=未连接 1=扫描中 2=已连接 3=连接失败 5=连接中 */
static const char* stText(int s) {
  switch (s) {
    case 1: return "扫描中";
    case 2: return "已连接";
    case 3: return "连接失败";
    case 5: return "连接中";
    default: return "未连接";
  }
}
static uint16_t stColor(int s) {
  switch (s) {
    case 1: return C_WARN;
    case 2: return C_OK;
    case 3: return C_BAD;
    case 5: return C_HI;
    default: return C_DIM;
  }
}

static void drawHeader() {
  tft.fillRect(78, 0, 50, 12, C_BG);
  tft.setTextSize(1);
  tft.setTextColor(C_LINE, C_BG);
  tft.setCursor(80, 2);
  tft.print("KEY v0.1");
}

static void drawStatus(int st, int rssi) {
  tft.fillRect(0, Y_ST, 128, 16, C_BG);
  drawCN(2, Y_ST, stText(st), stColor(st));
  tft.setTextSize(2);
  tft.setTextColor(C_HI, C_BG);
  tft.setCursor(60, Y_ST + 3);
  if (rssi == 0) {
    tft.print("--");
  } else {
    tft.print(rssi);
  }
  tft.setTextSize(1);
  tft.setTextColor(C_DIM, C_BG);
  tft.setCursor(112, Y_ST + 5);
  tft.print("dBm");
}

static void drawFrames(uint32_t n, const char* hex) {
  tft.setTextSize(1);
  tft.setTextColor(C_LINE, C_BG);
  tft.setCursor(2, Y_FR);
  tft.print("f=");
  tft.print(n);
  tft.print("  ");
  tft.setTextColor(C_DIM, C_BG);
  char buf[14];
  strncpy(buf, hex, 13);
  buf[13] = 0;
  tft.print(buf);
}

/* 三个按钮行：按下时整行反白 */
static void drawBtnRow(int i, bool down) {
  const int y = Y_BTN0 + i * 16;
  if (down) {
    tft.fillRect(0, y, 128, 16, C_OK);
  } else {
    tft.fillRect(0, y, 128, 16, C_BG);
    tft.drawFastHLine(0, y, 128, 0x2104);
  }
  drawCN(2, y, gBtn[i].cn, down ? C_BG : C_LINE);
  tft.setTextSize(1);
  tft.setTextColor(down ? C_BG : C_DIM, down ? C_OK : C_BG);
  tft.setCursor(96, y + 5);
  tft.print("x");
  tft.print(gBtn[i].cnt);
}

static void drawAll(bool down0, bool down1, bool down2) {
  tft.fillScreen(C_BG);
  tft.drawRect(0, 0, 128, 160, 0x2104);
  drawHeader();
  drawScooter(C_LINE);
  drawStatus(gState <= 5 ? gState : 0, gRssi);
  drawFrames(gRxFrames, gLastHex);
  drawBtnRow(0, down0);
  drawBtnRow(1, down1);
  drawBtnRow(2, down2);
}

/* ============================== 三个按钮 ============================== */
static void scanButtons() {
  bool changed[3] = { false, false, false };
  for (int i = 0; i < 3; i++) {
    bool v = digitalRead(gBtn[i].pin);
    uint32_t now = millis();
    if (v != gBtn[i].raw) {
      gBtn[i].raw = v;
      gBtn[i].tChange = now;
    }
    if (now - gBtn[i].tChange > 40 && v != gBtn[i].stable) {
      gBtn[i].stable = v;
      changed[i] = true;
      if (v == LOW) {                    // 按下
        gBtn[i].cnt++;
        Serial.print("[KEY] ");
        Serial.print(gBtn[i].cn);
        Serial.print(" 第 ");
        Serial.print(gBtn[i].cnt);
        Serial.println(" 次按下（命令待协议，本版只打印）");
      } else {
        Serial.print("[KEY] ");
        Serial.print(gBtn[i].cn);
        Serial.println(" 松开");
      }
    }
  }
  for (int i = 0; i < 3; i++) {
    if (changed[i]) drawBtnRow(i, gBtn[i].stable == LOW);
  }
}

/* 真正的命令发出去要等协议确定，这里先留好口子 */
static void sendCmd(int which, const char* what) {
  // 等手机侧抓包确定「动作 → 明文 Command → 线上 18 字节密文帧」后填这里：
  //   1) 把网上记录下来的帧按 type/len 拆好
  //   2) 用 writeCharacteristic(handle 19 / 22 / 25) 发出去
  //   3) 判断返回值 false（GATT 忙）要重发
  Serial.print("[CMD] 待接线：");
  Serial.println(what);
  (void)which;
}

/* ============================== BLE ============================== */
static void setLastHex(const uint8_t* d, size_t n) {
  static const char* H = "0123456789abcdef";
  char buf[41];
  int k = 0;
  for (size_t i = 0; i < n && k < 38; i++) {
    buf[k++] = H[d[i] >> 4];
    buf[k++] = H[d[i] & 15];
  }
  buf[k] = 0;
  if (gMux && xSemaphoreTake(gMux, portMAX_DELAY) == pdTRUE) {
    strncpy(gLastHex, buf, 40);
    gLastHex[40] = 0;
    xSemaphoreGive(gMux);
  }
}

static void notifyCB(BLERemoteCharacteristic* c, uint8_t* data, size_t len, bool isNotify) {
  gRxFrames++;
  setLastHex(data, len);
  (void)c;
  (void)isNotify;
}

class ScanCB : public BLEAdvertisedDeviceCallbacks {
  void onResult(BLEAdvertisedDevice d) {
    String a = d.getAddress().toString().c_str();
    String nm = d.getName().c_str();
    if (nm.equalsIgnoreCase(TARGET_NAME) || a.equalsIgnoreCase(TARGET_MAC)) {
      strncpy(gAddr, a.c_str(), sizeof(gAddr) - 1);
      gAddr[sizeof(gAddr) - 1] = 0;
      gRssi = d.getRSSI();
      Serial.print("[BLE] 发现车机 ");
      Serial.print(a);
      Serial.print(" rssi=");
      Serial.println(gRssi);
    }
  }
};

static bool connectBike() {
  gState = 5;
  gCli = BLEDevice::createClient();
  if (gCli == NULL) {
    gState = 3;
    return false;
  }
  if (!gCli->connect(BLEAddress(std::string(gAddr)))) {
    Serial.println("[BLE] 连接失败");
    delete gCli;
    gCli = NULL;
    gState = 3;
    return false;
  }
  gRssi = gCli->getRssi();
  Serial.print("[BLE] 已连接 ");
  Serial.println(gAddr);

  BLERemoteService* svc = gCli->getService(BLEUUID(SVC_UUID));
  if (svc == NULL) {
    Serial.println("[BLE] 找不到 0xFF78，断开");
    gCli->disconnect();
    delete gCli;
    gCli = NULL;
    gState = 3;
    return false;
  }
  int n = 0;
  std::map<std::string, BLERemoteCharacteristic*>* cs = svc->getCharacteristics();
  for (std::map<std::string, BLERemoteCharacteristic*>::iterator it = cs->begin();
       it != cs->end(); ++it) {
    BLERemoteCharacteristic* c = it->second;
    if (c->canNotify()) {
      c->registerForNotify(notifyCB);
      n++;
      Serial.print("[BLE] 订阅 ");
      Serial.println(c->getUUID().toString().c_str());
    }
  }
  gNotifyChr = n;
  gState = 2;
  return true;
}

static void bleTask(void* pv) {
  BLEDevice::init("AIMA-KEY");
  BLEDevice::setPower(ESP_PWR_LVL_P9);
  BLEScan* sc = BLEDevice::getScan();
  sc->setAdvertisedDeviceCallbacks(new ScanCB(), true);
  sc->setActiveScan(true);
  sc->setInterval(80);
  sc->setWindow(60);
  Serial.println("[BLE] 适配器已启动，开始找车");

  for (;;) {
    if (gState == 2) {
      if (gCli && gCli->isConnected()) {
        vTaskDelay(pdMS_TO_TICKS(500));
        continue;
      }
      Serial.println("[BLE] 链路掉了");
      if (gCli) {
        gCli->disconnect();
        delete gCli;
        gCli = NULL;
      }
      gState = 0;
    }
    gState = 1;
    sc->start(3, false);
    sc->clearResults();
    if (!connectBike()) {
      vTaskDelay(pdMS_TO_TICKS(2000));
    }
    vTaskDelay(pdMS_TO_TICKS(200));
  }
}

/* ============================== 主流程 ============================== */
static int      lastSt = -99;
static int      lastRssi = -999;
static uint32_t lastFr = 0xFFFFFFFF;
static char     lastHexCopy[41] = "";
static uint32_t lastInfo = 0;

void setup() {
  Serial.begin(115200);
  delay(300);
  Serial.println();
  Serial.println("=== AimaEnhance ESP32-C3 蓝牙钥匙 v0.1（面板验证版）===");

  pinMode(PIN_BLK, OUTPUT);
  digitalWrite(PIN_BLK, HIGH);

  for (int i = 0; i < 3; i++) {
    pinMode(gBtn[i].pin, INPUT_PULLUP);
    gBtn[i].raw = gBtn[i].stable = digitalRead(gBtn[i].pin);
  }

  SPI.begin(PIN_SCK, -1, PIN_MOSI, -1);
  if (TFT_TAB == 1)      tft.initR(INITR_GREENTAB);
  else if (TFT_TAB == 2) tft.initR(INITR_REDTAB);
  else                   tft.initR(INITR_BLACKTAB);
  tft.setRotation(0);
  tft.fillScreen(C_BG);
  tft.setTextWrap(false);

  // 开机页
  tft.setTextSize(2);
  tft.setTextColor(C_HI, C_BG);
  tft.setCursor(8, 24);
  tft.print("AIMA");
  tft.setCursor(8, 48);
  tft.print("KEY");
  drawCN(8, 82, "蓝牙钥匙", C_LINE);
  tft.setTextSize(1);
  tft.setTextColor(C_DIM, C_BG);
  tft.setCursor(8, 112);
  tft.print("ESP32-C3 / v0.1");
  tft.setCursor(8, 126);
  tft.print("buttons: 1 0 3");
  delay(1200);

  gMux = xSemaphoreCreateMutex();
  drawAll(false, false, false);

  xTaskCreate(bleTask, "ble", 8192, NULL, 1, NULL);
  Serial.println("[UI] 界面就绪");
}

void loop() {
  scanButtons();

  uint32_t now = millis();
  if (now - lastInfo > 400) {
    lastInfo = now;
    int st = gState;
    int rs = gRssi;
    uint32_t fr = gRxFrames;
    char hexCopy[41];
    if (gMux && xSemaphoreTake(gMux, portMAX_DELAY) == pdTRUE) {
      strncpy(hexCopy, gLastHex, 40);
      hexCopy[40] = 0;
      xSemaphoreGive(gMux);
    } else {
      strcpy(hexCopy, "----------------");
    }
    if (st != lastSt || rs != lastRssi) {
      drawStatus(st, rs);
      lastSt = st;
      lastRssi = rs;
    }
    if (fr != lastFr || strcmp(hexCopy, lastHexCopy) != 0) {
      drawFrames(fr, hexCopy);
      lastFr = fr;
      strncpy(lastHexCopy, hexCopy, 40);
      lastHexCopy[40] = 0;
    }
  }
  delay(20);
}

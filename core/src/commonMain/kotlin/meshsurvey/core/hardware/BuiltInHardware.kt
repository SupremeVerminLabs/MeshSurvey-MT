package meshsurvey.core.hardware

/**
 * The hardware catalog that comes with the app, in the same JSON format as user and pack files. Generated from well-known
 * public specs and, for WisBlock parts, the sizes and slots in the hardware pack's sidecars (no models or pictures). Only
 * well-known figures are filled in; the rest stays empty. Regenerate with tools/hardware/gen_catalog.py.
 */
object BuiltInHardware {
    val items: List<HwItem> by lazy { HwJson.parse(JSON, HwItem.BUILT_IN).items }

    const val JSON = """{
 "format": "meshsurvey-hardware",
 "version": 1,
 "items": [
  {
   "id": "rak19007",
   "category": "BASEBOARD",
   "manufacturer": "RAKwireless",
   "model": "RAK19007",
   "summary": "WisBlock Base Board (2nd gen): one core slot, four sensor slots (A, B on top; C, D underneath) and an IO slot; USB-C, battery and solar connectors",
   "sizeMm": [
    60,
    30,
    12.94
   ],
   "connectors": [
    {
     "name": "USB-C",
     "kind": "USB-C"
    },
    {
     "name": "Battery",
     "kind": "JST 2-pin"
    },
    {
     "name": "Solar",
     "kind": "JST 2-pin"
    }
   ],
   "power": {
    "volts": 3.7,
    "inputVolts": "USB 5 V, Li-ion 3.7 V, solar 5 V"
   },
   "tags": [
    "wisblock",
    "slots:A,B,C,D,CORE,IO"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ]
  },
  {
   "id": "rak4631",
   "category": "CORE",
   "manufacturer": "RAKwireless",
   "model": "RAK4631",
   "summary": "WisBlock core: Nordic nRF52840 with a Semtech SX1262 LoRa radio",
   "sizeMm": [
    20,
    30,
    4.41
   ],
   "radio": {
    "chip": "nRF52840 + SX1262",
    "maxTxDbm": 22,
    "protocols": [
     "LoRa"
    ]
   },
   "power": {
    "volts": 3.7,
    "listenMa": 11,
    "txExtraMa": 110,
    "gpsMa": 25
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "fitsWith": [
    "rak19007:CORE"
   ],
   "tags": [
    "wisblock",
    "core"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Power figures are the app's rough typical figures (screen off, Bluetooth on); measure yours for a real plan."
  },
  {
   "id": "rak11310",
   "category": "CORE",
   "manufacturer": "RAKwireless",
   "model": "RAK11310",
   "summary": "WisBlock core: Raspberry Pi RP2040 with a Semtech SX1262 LoRa radio",
   "sizeMm": [
    20,
    30,
    4.71
   ],
   "radio": {
    "chip": "RP2040 + SX1262",
    "maxTxDbm": 22,
    "protocols": [
     "LoRa"
    ]
   },
   "firmware": [
    "Meshtastic"
   ],
   "fitsWith": [
    "rak19007:CORE"
   ],
   "tags": [
    "wisblock",
    "core"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ]
  },
  {
   "id": "rak1901",
   "category": "MODULE",
   "manufacturer": "RAKwireless",
   "model": "RAK1901",
   "summary": "WisBlock Temperature and humidity",
   "sizeMm": [
    10,
    10,
    2.16
   ],
   "fitsWith": [
    "rak19007:A",
    "rak19007:B",
    "rak19007:C",
    "rak19007:D"
   ],
   "tags": [
    "wisblock",
    "sensor",
    "chip:Sensirion SHTC3"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder."
  },
  {
   "id": "rak1902",
   "category": "MODULE",
   "manufacturer": "RAKwireless",
   "model": "RAK1902",
   "summary": "WisBlock Barometric pressure",
   "sizeMm": [
    10,
    10,
    2.17
   ],
   "fitsWith": [
    "rak19007:A",
    "rak19007:B",
    "rak19007:C",
    "rak19007:D"
   ],
   "tags": [
    "wisblock",
    "sensor",
    "chip:ST LPS22HB"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder."
  },
  {
   "id": "rak1903",
   "category": "MODULE",
   "manufacturer": "RAKwireless",
   "model": "RAK1903",
   "summary": "WisBlock Ambient light",
   "sizeMm": [
    10,
    10,
    2.06
   ],
   "fitsWith": [
    "rak19007:A",
    "rak19007:C",
    "rak19007:D"
   ],
   "tags": [
    "wisblock",
    "sensor",
    "chip:TI OPT3001DNPR"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder."
  },
  {
   "id": "rak1904",
   "category": "MODULE",
   "manufacturer": "RAKwireless",
   "model": "RAK1904",
   "summary": "WisBlock 3-axis acceleration",
   "sizeMm": [
    10,
    10,
    2.42
   ],
   "fitsWith": [
    "rak19007:A",
    "rak19007:C",
    "rak19007:D"
   ],
   "tags": [
    "wisblock",
    "sensor",
    "chip:ST LIS3DH"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder."
  },
  {
   "id": "rak1905",
   "category": "MODULE",
   "manufacturer": "RAKwireless",
   "model": "RAK1905",
   "summary": "WisBlock 9-axis motion",
   "sizeMm": [
    10,
    10,
    2.63
   ],
   "fitsWith": [
    "rak19007:A",
    "rak19007:B",
    "rak19007:C",
    "rak19007:D"
   ],
   "tags": [
    "wisblock",
    "sensor",
    "chip:TDK MPU-9250"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder."
  },
  {
   "id": "rak1906",
   "category": "MODULE",
   "manufacturer": "RAKwireless",
   "model": "RAK1906",
   "summary": "WisBlock Environmental Sensor",
   "sizeMm": [
    10,
    10,
    2.33
   ],
   "fitsWith": [
    "rak19007:A",
    "rak19007:B",
    "rak19007:C",
    "rak19007:D"
   ],
   "tags": [
    "wisblock",
    "sensor",
    "chip:Bosch BME680"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder."
  },
  {
   "id": "rak12002",
   "category": "MODULE",
   "manufacturer": "RAKwireless",
   "model": "RAK12002",
   "summary": "WisBlock Real-time clock",
   "sizeMm": [
    10,
    10,
    2.67
   ],
   "fitsWith": [
    "rak19007:A",
    "rak19007:B",
    "rak19007:C",
    "rak19007:D"
   ],
   "tags": [
    "wisblock",
    "sensor",
    "chip:Micro Crystal RV-3028-C7"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder."
  },
  {
   "id": "rak12010",
   "category": "MODULE",
   "manufacturer": "RAKwireless",
   "model": "RAK12010",
   "summary": "WisBlock Ambient light",
   "sizeMm": [
    10,
    10,
    3.28
   ],
   "fitsWith": [
    "rak19007:A",
    "rak19007:B",
    "rak19007:C",
    "rak19007:D"
   ],
   "tags": [
    "wisblock",
    "sensor",
    "chip:Vishay VEML7700"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder."
  },
  {
   "id": "rak12019",
   "category": "MODULE",
   "manufacturer": "RAKwireless",
   "model": "RAK12019",
   "summary": "WisBlock UV and ambient light",
   "sizeMm": [
    10,
    10,
    1.57
   ],
   "fitsWith": [
    "rak19007:C",
    "rak19007:D"
   ],
   "tags": [
    "wisblock",
    "sensor",
    "chip:Lite-On LTR-390UV-01"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder."
  },
  {
   "id": "rak12500",
   "category": "MODULE",
   "manufacturer": "RAKwireless",
   "model": "RAK12500",
   "summary": "WisBlock GNSS location",
   "sizeMm": [
    10,
    23,
    2.92
   ],
   "fitsWith": [
    "rak19007:A",
    "rak19007:C"
   ],
   "tags": [
    "wisblock",
    "sensor",
    "chip:u-blox ZOE-M8Q"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder."
  },
  {
   "id": "rak19003",
   "category": "BASEBOARD",
   "manufacturer": "RAKwireless",
   "model": "RAK19003",
   "summary": "WisBlock Mini base board: one core slot and fewer sensor slots, for small builds",
   "tags": [
    "wisblock"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ]
  },
  {
   "id": "rak3312",
   "category": "CORE",
   "manufacturer": "RAKwireless",
   "model": "RAK3312",
   "summary": "WisBlock core: Espressif ESP32-S3 with a Semtech SX1262 LoRa radio",
   "radio": {
    "chip": "ESP32-S3 + SX1262",
    "maxTxDbm": 22
   },
   "tags": [
    "wisblock",
    "core"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ]
  },
  {
   "id": "rak3401",
   "category": "CORE",
   "manufacturer": "RAKwireless",
   "model": "RAK3401",
   "summary": "WisBlock core: Nordic nRF52840 with no LoRa radio of its own, made to pair with the RAK13302 1 W LoRa module in the IO slot",
   "fitsWith": [
    "rak19007:CORE"
   ],
   "tags": [
    "wisblock",
    "core"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ],
   "notes": "The radio and its output come from the RAK13302 module; add it to the build."
  },
  {
   "id": "wismesh-repeater-mini",
   "category": "SOLAR_REPEATER",
   "manufacturer": "RAKwireless",
   "model": "WisMesh Repeater Mini",
   "summary": "Small solar repeater in a weatherproof case, built on WisBlock",
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "solar",
    "repeater",
    "wisblock"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ]
  },
  {
   "id": "wismesh-repeater",
   "category": "SOLAR_REPEATER",
   "manufacturer": "RAKwireless",
   "model": "WisMesh Repeater",
   "summary": "Full-size solar repeater with a larger panel and battery, built on WisBlock",
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "solar",
    "repeater",
    "wisblock"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ]
  },
  {
   "id": "wismesh-pocket",
   "category": "HANDHELD",
   "manufacturer": "RAKwireless",
   "model": "WisMesh Pocket",
   "summary": "Handheld mesh radio with screen and battery, built on WisBlock",
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "handheld",
    "wisblock"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ]
  },
  {
   "id": "wismesh-tag",
   "category": "HANDHELD",
   "manufacturer": "RAKwireless",
   "model": "WisMesh Tag",
   "summary": "Small tracker tag with GNSS",
   "firmware": [
    "Meshtastic"
   ],
   "tags": [
    "tracker"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ]
  },
  {
   "id": "rak-unify-enclosure",
   "category": "ENCLOSURE",
   "manufacturer": "RAKwireless",
   "model": "Unify Enclosure",
   "summary": "Weatherproof case family sized for WisBlock base boards, with mounting options",
   "tags": [
    "wisblock",
    "weatherproof"
   ],
   "links": [
    {
     "label": "RAKwireless",
     "url": "https://www.rakwireless.com"
    }
   ]
  },
  {
   "id": "heltec-v3",
   "category": "DEVICE",
   "manufacturer": "Heltec",
   "model": "WiFi LoRa 32 V3",
   "summary": "ESP32-S3 board with SX1262 radio and a small OLED screen",
   "radio": {
    "chip": "ESP32-S3 + SX1262",
    "maxTxDbm": 22
   },
   "power": {
    "volts": 3.7,
    "listenMa": 48,
    "txExtraMa": 110,
    "screenMa": 12
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "connectors": [
    {
     "name": "Antenna",
     "kind": "U.FL / IPEX"
    },
    {
     "name": "USB-C",
     "kind": "USB-C"
    },
    {
     "name": "Battery",
     "kind": "JST 1.25 mm 2-pin"
    }
   ],
   "tags": [
    "esp32"
   ],
   "links": [
    {
     "label": "Heltec",
     "url": "https://heltec.org"
    }
   ],
   "notes": "Power figures are the app's rough typical figures; ESP32 boards draw much more than nRF52 boards."
  },
  {
   "id": "heltec-v4",
   "category": "DEVICE",
   "manufacturer": "Heltec",
   "model": "WiFi LoRa 32 V4",
   "summary": "Newer ESP32-S3 board in the V3 family; check the maker's page for its radio output",
   "radio": {
    "chip": "ESP32-S3 + SX1262"
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "esp32"
   ],
   "links": [
    {
     "label": "Heltec",
     "url": "https://heltec.org"
    }
   ]
  },
  {
   "id": "heltec-t114",
   "category": "DEVICE",
   "manufacturer": "Heltec",
   "model": "Mesh Node T114",
   "summary": "nRF52840 board with SX1262 radio, low power, optional screen",
   "radio": {
    "chip": "nRF52840 + SX1262",
    "maxTxDbm": 22
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "nrf52"
   ],
   "links": [
    {
     "label": "Heltec",
     "url": "https://heltec.org"
    }
   ]
  },
  {
   "id": "heltec-wireless-tracker",
   "category": "DEVICE",
   "manufacturer": "Heltec",
   "model": "Wireless Tracker",
   "summary": "ESP32-S3 board with SX1262 radio, GNSS and a colour screen",
   "radio": {
    "chip": "ESP32-S3 + SX1262",
    "maxTxDbm": 22
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "esp32",
    "gps"
   ],
   "links": [
    {
     "label": "Heltec",
     "url": "https://heltec.org"
    }
   ]
  },
  {
   "id": "lilygo-tbeam",
   "category": "DEVICE",
   "manufacturer": "LilyGO",
   "model": "T-Beam",
   "summary": "ESP32 board with LoRa radio (SX1276 or SX1262 by version), GPS and an 18650 cell holder",
   "radio": {
    "chip": "ESP32 + SX1276 or SX1262"
   },
   "power": {
    "volts": 3.7,
    "listenMa": 55,
    "txExtraMa": 110,
    "gpsMa": 30,
    "screenMa": 12
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "esp32",
    "gps",
    "18650"
   ],
   "links": [
    {
     "label": "LilyGO",
     "url": "https://lilygo.cc"
    }
   ],
   "notes": "Several hardware versions; check yours."
  },
  {
   "id": "lilygo-tbeam-supreme",
   "category": "DEVICE",
   "manufacturer": "LilyGO",
   "model": "T-Beam Supreme",
   "summary": "ESP32-S3 board with SX1262 radio, GNSS, sensors and an 18650 holder",
   "radio": {
    "chip": "ESP32-S3 + SX1262",
    "maxTxDbm": 22
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "esp32",
    "gps",
    "18650"
   ],
   "links": [
    {
     "label": "LilyGO",
     "url": "https://lilygo.cc"
    }
   ]
  },
  {
   "id": "lilygo-techo",
   "category": "HANDHELD",
   "manufacturer": "LilyGO",
   "model": "T-Echo",
   "summary": "nRF52840 handheld with SX1262 radio, e-paper screen and GPS",
   "radio": {
    "chip": "nRF52840 + SX1262",
    "maxTxDbm": 22
   },
   "power": {
    "volts": 3.7,
    "listenMa": 9,
    "txExtraMa": 110,
    "gpsMa": 25
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "nrf52",
    "gps",
    "e-paper"
   ],
   "links": [
    {
     "label": "LilyGO",
     "url": "https://lilygo.cc"
    }
   ]
  },
  {
   "id": "lilygo-tdeck",
   "category": "HANDHELD",
   "manufacturer": "LilyGO",
   "model": "T-Deck",
   "summary": "ESP32-S3 handheld with keyboard, colour screen and SX1262 radio",
   "radio": {
    "chip": "ESP32-S3 + SX1262",
    "maxTxDbm": 22
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "esp32",
    "keyboard"
   ],
   "links": [
    {
     "label": "LilyGO",
     "url": "https://lilygo.cc"
    }
   ]
  },
  {
   "id": "lilygo-t3",
   "category": "DEVICE",
   "manufacturer": "LilyGO",
   "model": "T3 (LoRa32)",
   "summary": "ESP32 board with SX1276 radio and small OLED",
   "radio": {
    "chip": "ESP32 + SX1276",
    "maxTxDbm": 20
   },
   "firmware": [
    "Meshtastic"
   ],
   "tags": [
    "esp32"
   ],
   "links": [
    {
     "label": "LilyGO",
     "url": "https://lilygo.cc"
    }
   ]
  },
  {
   "id": "lilygo-t3-s3",
   "category": "DEVICE",
   "manufacturer": "LilyGO",
   "model": "T3-S3",
   "summary": "ESP32-S3 board with LoRa radio (SX1262 on the common version) and small OLED",
   "radio": {
    "chip": "ESP32-S3 + SX1262",
    "maxTxDbm": 22
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "esp32"
   ],
   "links": [
    {
     "label": "LilyGO",
     "url": "https://lilygo.cc"
    }
   ]
  },
  {
   "id": "sensecap-t1000e",
   "category": "HANDHELD",
   "manufacturer": "Seeed Studio",
   "model": "SenseCAP T1000-E",
   "summary": "Card-sized tracker: nRF52840 with LR1110 radio and GNSS",
   "radio": {
    "chip": "nRF52840 + LR1110",
    "maxTxDbm": 22
   },
   "power": {
    "volts": 3.7,
    "listenMa": 8,
    "txExtraMa": 110,
    "gpsMa": 20
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "nrf52",
    "gps",
    "tracker"
   ],
   "links": [
    {
     "label": "Seeed Studio",
     "url": "https://www.seeedstudio.com"
    }
   ]
  },
  {
   "id": "seeed-xiao-nrf52-wio-sx1262",
   "category": "DEV_BOARD",
   "manufacturer": "Seeed Studio",
   "model": "XIAO nRF52840 + Wio-SX1262",
   "summary": "Tiny nRF52840 board with a plug-on SX1262 radio",
   "radio": {
    "chip": "nRF52840 + SX1262",
    "maxTxDbm": 22
   },
   "power": {
    "volts": 3.7,
    "listenMa": 8,
    "txExtraMa": 110
   },
   "firmware": [
    "Meshtastic",
    "MeshCore"
   ],
   "tags": [
    "nrf52"
   ],
   "links": [
    {
     "label": "Seeed Studio",
     "url": "https://www.seeedstudio.com"
    }
   ]
  },
  {
   "id": "station-g2",
   "category": "DEVICE",
   "manufacturer": "B&Q Consulting",
   "model": "Station G2",
   "summary": "ESP32-S3 base station with an SX1262 radio and a power amplifier for high output",
   "radio": {
    "chip": "ESP32-S3 + SX1262 + PA"
   },
   "firmware": [
    "Meshtastic"
   ],
   "tags": [
    "esp32",
    "high-power"
   ],
   "notes": "High output: check the maker's figure and your local power limit before planning with it."
  },
  {
   "id": "rpi-pico",
   "category": "DEV_BOARD",
   "manufacturer": "Raspberry Pi",
   "model": "Pico",
   "summary": "RP2040 microcontroller board (add a LoRa module)",
   "sizeMm": [
    51,
    21
   ],
   "tags": [
    "rp2040"
   ],
   "links": [
    {
     "label": "Raspberry Pi",
     "url": "https://www.raspberrypi.com"
    }
   ]
  },
  {
   "id": "esp32-s3-devkitc",
   "category": "DEV_BOARD",
   "manufacturer": "Espressif",
   "model": "ESP32-S3-DevKitC-1",
   "summary": "ESP32-S3 development board (add a LoRa module)",
   "tags": [
    "esp32"
   ],
   "links": [
    {
     "label": "Espressif",
     "url": "https://www.espressif.com"
    }
   ]
  },
  {
   "id": "nrf52840-dk",
   "category": "DEV_BOARD",
   "manufacturer": "Nordic Semiconductor",
   "model": "nRF52840 DK",
   "summary": "nRF52840 development kit (add a LoRa module)",
   "tags": [
    "nrf52"
   ],
   "links": [
    {
     "label": "Nordic",
     "url": "https://www.nordicsemi.com"
    }
   ]
  },
  {
   "id": "generic-sx1262",
   "category": "TRANSCEIVER",
   "manufacturer": "Generic",
   "model": "SX1262 module",
   "summary": "Semtech SX1262 LoRa radio module, up to +22 dBm at the chip",
   "radio": {
    "chip": "SX1262",
    "bandsMhz": [
     "868",
     "915"
    ],
    "maxTxDbm": 22
   }
  },
  {
   "id": "generic-sx1276",
   "category": "TRANSCEIVER",
   "manufacturer": "Generic",
   "model": "SX1276 module",
   "summary": "Semtech SX1276 LoRa radio module, up to +20 dBm at the chip",
   "radio": {
    "chip": "SX1276",
    "bandsMhz": [
     "868",
     "915"
    ],
    "maxTxDbm": 20
   }
  },
  {
   "id": "generic-lr1110",
   "category": "TRANSCEIVER",
   "manufacturer": "Generic",
   "model": "LR1110 module",
   "summary": "Semtech LR1110 LoRa radio with GNSS and Wi-Fi scanning",
   "radio": {
    "chip": "LR1110",
    "maxTxDbm": 22
   }
  },
  {
   "id": "ant-stub-2",
   "category": "ANTENNA",
   "manufacturer": "Generic",
   "model": "Stub antenna, about 2 dBi",
   "antenna": {
    "gainDbi": 2.0,
    "kind": "stub",
    "bandMhz": "915"
   },
   "notes": "Typical gain for this kind; use the maker's figure for yours."
  },
  {
   "id": "ant-whip-3",
   "category": "ANTENNA",
   "manufacturer": "Generic",
   "model": "Whip antenna, about 3 dBi",
   "antenna": {
    "gainDbi": 3.0,
    "kind": "whip",
    "bandMhz": "915"
   },
   "notes": "Typical gain for this kind; use the maker's figure for yours."
  },
  {
   "id": "ant-omni-5",
   "category": "ANTENNA",
   "manufacturer": "Generic",
   "model": "Fibreglass omni, about 5.8 dBi",
   "antenna": {
    "gainDbi": 5.8,
    "kind": "fibreglass omni",
    "bandMhz": "915"
   },
   "notes": "Typical gain for this kind; use the maker's figure for yours."
  },
  {
   "id": "ant-yagi-9",
   "category": "ANTENNA",
   "manufacturer": "Generic",
   "model": "Yagi, about 9 dBi",
   "antenna": {
    "gainDbi": 9.0,
    "kind": "yagi",
    "bandMhz": "915"
   },
   "notes": "Typical gain for this kind; use the maker's figure for yours."
  },
  {
   "id": "coax-rg174",
   "category": "FEEDLINE",
   "manufacturer": "Generic",
   "model": "RG-174 cable",
   "feedline": {
    "coax": "RG174",
    "metres": 1
   },
   "notes": "Loss from the RF calculator's typical figures; set the length in the build."
  },
  {
   "id": "coax-rg58",
   "category": "FEEDLINE",
   "manufacturer": "Generic",
   "model": "RG-58 cable",
   "feedline": {
    "coax": "RG58",
    "metres": 1
   },
   "notes": "Loss from the RF calculator's typical figures; set the length in the build."
  },
  {
   "id": "coax-lmr195",
   "category": "FEEDLINE",
   "manufacturer": "Generic",
   "model": "LMR-195 cable",
   "feedline": {
    "coax": "LMR195",
    "metres": 1
   },
   "notes": "Loss from the RF calculator's typical figures; set the length in the build."
  },
  {
   "id": "coax-lmr240",
   "category": "FEEDLINE",
   "manufacturer": "Generic",
   "model": "LMR-240 cable",
   "feedline": {
    "coax": "LMR240",
    "metres": 1
   },
   "notes": "Loss from the RF calculator's typical figures; set the length in the build."
  },
  {
   "id": "coax-lmr400",
   "category": "FEEDLINE",
   "manufacturer": "Generic",
   "model": "LMR-400 cable",
   "feedline": {
    "coax": "LMR400",
    "metres": 1
   },
   "notes": "Loss from the RF calculator's typical figures; set the length in the build."
  },
  {
   "id": "coax-lmr600",
   "category": "FEEDLINE",
   "manufacturer": "Generic",
   "model": "LMR-600 cable",
   "feedline": {
    "coax": "LMR600",
    "metres": 1
   },
   "notes": "Loss from the RF calculator's typical figures; set the length in the build."
  },
  {
   "id": "conn-sma",
   "category": "CONNECTOR",
   "manufacturer": "Generic",
   "model": "SMA connector or adapter",
   "notes": "About 0.15 dB each, a typical figure."
  },
  {
   "id": "conn-n",
   "category": "CONNECTOR",
   "manufacturer": "Generic",
   "model": "N connector or adapter",
   "notes": "About 0.15 dB each, a typical figure."
  },
  {
   "id": "conn-ufl-sma",
   "category": "CONNECTOR",
   "manufacturer": "Generic",
   "model": "U.FL to SMA pigtail",
   "notes": "About 0.15 dB each, a typical figure."
  },
  {
   "id": "batt-18650-3000",
   "category": "BATTERY",
   "manufacturer": "Generic",
   "model": "18650 cell, 3000 mAh",
   "battery": {
    "mah": 3000,
    "volts": 3.6,
    "chemistry": "Li-ion"
   },
   "sizeMm": [
    18,
    65,
    18
   ]
  },
  {
   "id": "batt-lipo-1200",
   "category": "BATTERY",
   "manufacturer": "Generic",
   "model": "LiPo pouch, 1200 mAh",
   "battery": {
    "mah": 1200,
    "volts": 3.7,
    "chemistry": "LiPo"
   }
  },
  {
   "id": "batt-lipo-3200",
   "category": "BATTERY",
   "manufacturer": "Generic",
   "model": "LiPo pouch, 3200 mAh",
   "battery": {
    "mah": 3200,
    "volts": 3.7,
    "chemistry": "LiPo"
   }
  },
  {
   "id": "batt-lifepo4-6000",
   "category": "BATTERY",
   "manufacturer": "Generic",
   "model": "LiFePO4, 6000 mAh",
   "battery": {
    "mah": 6000,
    "volts": 3.2,
    "chemistry": "LiFePO4"
   },
   "notes": "Needs a charger made for LiFePO4."
  },
  {
   "id": "solar-1w",
   "category": "SOLAR_PANEL",
   "manufacturer": "Generic",
   "model": "1 W panel, 5 V",
   "solar": {
    "watts": 1,
    "volts": 5
   }
  },
  {
   "id": "solar-2w",
   "category": "SOLAR_PANEL",
   "manufacturer": "Generic",
   "model": "2 W panel, 6 V",
   "solar": {
    "watts": 2,
    "volts": 6
   }
  },
  {
   "id": "solar-5w",
   "category": "SOLAR_PANEL",
   "manufacturer": "Generic",
   "model": "5 W panel, 6 V",
   "solar": {
    "watts": 5,
    "volts": 6
   }
  },
  {
   "id": "solar-10w",
   "category": "SOLAR_PANEL",
   "manufacturer": "Generic",
   "model": "10 W panel, 6 V",
   "solar": {
    "watts": 10,
    "volts": 6
   }
  },
  {
   "id": "chg-board",
   "category": "CHARGER",
   "manufacturer": "Generic",
   "model": "Board's own charger",
   "charger": {
    "efficiency": 0.6,
    "kind": "linear"
   },
   "notes": "A simple charger on the board; about 60 % of the panel's rated output reaches the battery."
  },
  {
   "id": "chg-mppt",
   "category": "CHARGER",
   "manufacturer": "Generic",
   "model": "Small MPPT charger",
   "charger": {
    "efficiency": 0.75,
    "kind": "MPPT"
   },
   "notes": "About 75 % of the panel's rated output reaches the battery."
  },
  {
   "id": "box-ip65-small",
   "category": "ENCLOSURE",
   "manufacturer": "Generic",
   "model": "Small IP65 box",
   "sizeMm": [
    100,
    68,
    50
   ],
   "notes": "A typical size; change it to your box."
  },
  {
   "id": "box-ip65-medium",
   "category": "ENCLOSURE",
   "manufacturer": "Generic",
   "model": "Medium IP65 box",
   "sizeMm": [
    158,
    90,
    60
   ],
   "notes": "A typical size; change it to your box."
  },
  {
   "id": "mount-pole-clamp",
   "category": "MOUNT",
   "manufacturer": "Generic",
   "model": "Pole clamp"
  },
  {
   "id": "mount-tree-strap",
   "category": "MOUNT",
   "manufacturer": "Generic",
   "model": "Tree strap"
  },
  {
   "id": "mount-wall-bracket",
   "category": "MOUNT",
   "manufacturer": "Generic",
   "model": "Wall bracket"
  },
  {
   "id": "custom-pcb",
   "category": "CUSTOM",
   "model": "Custom PCB",
   "summary": "A placeholder for your own board; copy it into a hardware file and fill in your figures"
  }
 ]
}"""
}

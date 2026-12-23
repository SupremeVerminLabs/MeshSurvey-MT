# Sources and model fidelity

The machine-readable inventory is catalog.csv. Each record in hardware/index.json carries its official manufacturer product URL and source layout or CAD URL. The original 135 parts retain the earlier MeshSurvey catalog metadata. RAK19007, RAK4631 and RAK1906 are earlier STEP-based reconstructions. Another 123 RAK records use manufacturer STEP geometry. The RAK source index is https://downloads.rakwireless.com/3D_File/WisBlock/. Physical fit and manufacturer redistribution approval are outstanding. This archive is intended for private review.

The shared RAK detail geometries cover 12004 and 12009, 15003 through 15005, 18030 and 18031, and 18060 and 18061. These remain distinct products. Colors, screen contents, silkscreen, small parts and optional accessories may differ from real hardware. Models serve visualization only. No machining tolerances are asserted.

## Adafruit breakouts

The 15 breakout diagrams and preview meshes adapt the EAGLE designs credited to Adafruit Industries and the designers named in the included upstream notices. The original board files, README notices and available license texts are in credits/adafruit. Keep those materials with derived work and observe their Creative Commons Attribution-ShareAlike terms. The INA219 upstream README specifies Attribution-ShareAlike but its repository listing omitted a separate license text. Confirm the version before public reuse. These terms do not grant rights to unrelated manufacturer materials.

MeshSurvey extracted header nets, mounting holes, board bounds and component locations. It added simplified component bodies, 1.6 mm substrate thickness, colors, routing illustrations and lead overlays. Angled paths, detailed cutouts, edge shapes and bottom-side parts can be simplified or omitted. Wire traces represent suggested jumpers. These models cannot support a mechanical interference check. Store links may point to a revised board. In particular the original BME280 is distinct from later QT layouts.

## Electrical references

- [Heltec HTIT-WB32LA V3.2, pages 6–8](https://resource.heltec.cn/download/WiFi_LoRa_32_V3/datasheet/HTIT-WB32LA_V3.2.pdf#page=6)
- [Meshtastic Heltec V3 bus definitions](https://github.com/meshtastic/firmware/blob/develop/variants/esp32s3/heltec_v3/variant.h)
- [Espressif Heltec V3 GPIO constants](https://github.com/espressif/arduino-esp32/blob/master/variants/heltec_wifi_lora_32_V3/pins_arduino.h)
- [Seeed XIAO nRF52840 pin multiplexing](https://wiki.seeedstudio.com/XIAO-BLE-Sense-Pin-Multiplexing/)
- [Meshtastic telemetry sensors](https://meshtastic.org/docs/configuration/module/telemetry/)
- [Adafruit I²C address references](https://learn.adafruit.com/i2c-addresses/the-list)

Three.js 0.177.0 is distributed under the MIT license in source/THREE-LICENSE.txt. No vendor endorsement is claimed.

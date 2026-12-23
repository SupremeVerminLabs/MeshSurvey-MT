import json,glob,os,sys
# Usage: python3 gen_catalog.py <folder with the hardware pack's RAK*.json sidecars> [more folders]
# Writes core/src/commonMain/kotlin/meshsurvey/core/hardware/BuiltInHardware.kt. Reads only sizes and slots from the sidecars.
items=[]
def add(**k): items.append({x:y for x,y in k.items() if y not in (None,[],{},"")})
RAK=[{"label":"RAKwireless","url":"https://www.rakwireless.com"}]
HEL=[{"label":"Heltec","url":"https://heltec.org"}]
LIL=[{"label":"LilyGO","url":"https://lilygo.cc"}]
SEE=[{"label":"Seeed Studio","url":"https://www.seeedstudio.com"}]
MESH=["Meshtastic","MeshCore"]
SX="SX1262"
# --- WisBlock parts from Astra's sidecars (sizes and slots only; no models) ---
side={}
for d in sys.argv[1:]:
    for f in glob.glob(d+'/RAK*.json'):
        j=json.load(open(f)); side[j['sku']]=j
def env(j):
    e=j.get('cadEnvelopeMm',{}); s=j.get('sizeMm',{})
    w=s.get('width') or e.get('width'); dp=s.get('depth') or e.get('depth'); h=e.get('height')
    return [round(w,2),round(dp,2)]+([round(h,2)] if h else [])
b=side['RAK19007']
add(id="rak19007",category="BASEBOARD",manufacturer="RAKwireless",model="RAK19007",summary="WisBlock Base Board (2nd gen): one core slot, four sensor slots (A, B on top; C, D underneath) and an IO slot; USB-C, battery and solar connectors",
    sizeMm=env(b),connectors=[{"name":"USB-C","kind":"USB-C"},{"name":"Battery","kind":"JST 2-pin"},{"name":"Solar","kind":"JST 2-pin"}],
    power={"volts":3.7,"inputVolts":"USB 5 V, Li-ion 3.7 V, solar 5 V"},tags=["wisblock","slots:A,B,C,D,CORE,IO"],links=RAK)
for sku,cat,chip,summary,pw in [
 ("RAK4631","CORE","nRF52840 + SX1262","WisBlock core: Nordic nRF52840 with a Semtech SX1262 LoRa radio",{"volts":3.7,"listenMa":11,"txExtraMa":110,"gpsMa":25}),
 ("RAK11310","CORE","RP2040 + SX1262","WisBlock core: Raspberry Pi RP2040 with a Semtech SX1262 LoRa radio",None)]:
    j=side[sku]
    add(id=sku.lower(),category=cat,manufacturer="RAKwireless",model=sku,summary=summary,sizeMm=env(j),
        radio={"chip":chip,"maxTxDbm":22,"protocols":["LoRa"]},power=pw,firmware=MESH if sku=="RAK4631" else ["Meshtastic"],
        fitsWith=["rak19007:CORE"],tags=["wisblock","core"],links=RAK,
        notes="Power figures are the app's rough typical figures (screen off, Bluetooth on); measure yours for a real plan." if pw else "")
for sku in ["RAK1901","RAK1902","RAK1903","RAK1904","RAK1905","RAK1906","RAK12002","RAK12010","RAK12019","RAK12500"]:
    j=side[sku]
    slots=j.get('allowedSlots') or []
    add(id=sku.lower(),category="MODULE",manufacturer="RAKwireless",model=sku,summary=("WisBlock "+j.get('name','module')).replace("WisBlock WisBlock","WisBlock"),
        sizeMm=env(j),fitsWith=["rak19007:"+s for s in slots],tags=["wisblock","sensor"]+(["chip:"+j['chip']] if j.get('chip') else []),links=RAK,
        notes="Slots from the module's sidecar. Wiring, power and firmware support aren't checked by the builder.")
add(id="rak19003",category="BASEBOARD",manufacturer="RAKwireless",model="RAK19003",summary="WisBlock Mini base board: one core slot and fewer sensor slots, for small builds",tags=["wisblock"],links=RAK)
add(id="rak3312",category="CORE",manufacturer="RAKwireless",model="RAK3312",summary="WisBlock core: Espressif ESP32-S3 with a Semtech SX1262 LoRa radio",radio={"chip":"ESP32-S3 + SX1262","maxTxDbm":22},tags=["wisblock","core"],links=RAK)
add(id="rak3401",category="CORE",manufacturer="RAKwireless",model="RAK3401",summary="WisBlock core: Nordic nRF52840 with no LoRa radio of its own, made to pair with the RAK13302 1 W LoRa module in the IO slot",
    fitsWith=["rak19007:CORE"],tags=["wisblock","core"],links=RAK,notes="The radio and its output come from the RAK13302 module; add it to the build.")
add(id="wismesh-repeater-mini",category="SOLAR_REPEATER",manufacturer="RAKwireless",model="WisMesh Repeater Mini",summary="Small solar repeater in a weatherproof case, built on WisBlock",firmware=MESH,tags=["solar","repeater","wisblock"],links=RAK)
add(id="wismesh-repeater",category="SOLAR_REPEATER",manufacturer="RAKwireless",model="WisMesh Repeater",summary="Full-size solar repeater with a larger panel and battery, built on WisBlock",firmware=MESH,tags=["solar","repeater","wisblock"],links=RAK)
add(id="wismesh-pocket",category="HANDHELD",manufacturer="RAKwireless",model="WisMesh Pocket",summary="Handheld mesh radio with screen and battery, built on WisBlock",firmware=MESH,tags=["handheld","wisblock"],links=RAK)
add(id="wismesh-tag",category="HANDHELD",manufacturer="RAKwireless",model="WisMesh Tag",summary="Small tracker tag with GNSS",firmware=["Meshtastic"],tags=["tracker"],links=RAK)
add(id="rak-unify-enclosure",category="ENCLOSURE",manufacturer="RAKwireless",model="Unify Enclosure",summary="Weatherproof case family sized for WisBlock base boards, with mounting options",tags=["wisblock","weatherproof"],links=RAK)
# Heltec
add(id="heltec-v3",category="DEVICE",manufacturer="Heltec",model="WiFi LoRa 32 V3",summary="ESP32-S3 board with SX1262 radio and a small OLED screen",radio={"chip":"ESP32-S3 + SX1262","maxTxDbm":22},
    power={"volts":3.7,"listenMa":48,"txExtraMa":110,"screenMa":12},firmware=MESH,connectors=[{"name":"Antenna","kind":"U.FL / IPEX"},{"name":"USB-C","kind":"USB-C"},{"name":"Battery","kind":"JST 1.25 mm 2-pin"}],tags=["esp32"],links=HEL,
    notes="Power figures are the app's rough typical figures; ESP32 boards draw much more than nRF52 boards.")
add(id="heltec-v4",category="DEVICE",manufacturer="Heltec",model="WiFi LoRa 32 V4",summary="Newer ESP32-S3 board in the V3 family; check the maker's page for its radio output",radio={"chip":"ESP32-S3 + SX1262"},firmware=MESH,tags=["esp32"],links=HEL)
add(id="heltec-t114",category="DEVICE",manufacturer="Heltec",model="Mesh Node T114",summary="nRF52840 board with SX1262 radio, low power, optional screen",radio={"chip":"nRF52840 + SX1262","maxTxDbm":22},firmware=MESH,tags=["nrf52"],links=HEL)
add(id="heltec-wireless-tracker",category="DEVICE",manufacturer="Heltec",model="Wireless Tracker",summary="ESP32-S3 board with SX1262 radio, GNSS and a colour screen",radio={"chip":"ESP32-S3 + SX1262","maxTxDbm":22},firmware=MESH,tags=["esp32","gps"],links=HEL)
# LilyGO
add(id="lilygo-tbeam",category="DEVICE",manufacturer="LilyGO",model="T-Beam",summary="ESP32 board with LoRa radio (SX1276 or SX1262 by version), GPS and an 18650 cell holder",radio={"chip":"ESP32 + SX1276 or SX1262"},
    power={"volts":3.7,"listenMa":55,"txExtraMa":110,"gpsMa":30,"screenMa":12},firmware=MESH,tags=["esp32","gps","18650"],links=LIL,notes="Several hardware versions; check yours.")
add(id="lilygo-tbeam-supreme",category="DEVICE",manufacturer="LilyGO",model="T-Beam Supreme",summary="ESP32-S3 board with SX1262 radio, GNSS, sensors and an 18650 holder",radio={"chip":"ESP32-S3 + SX1262","maxTxDbm":22},firmware=MESH,tags=["esp32","gps","18650"],links=LIL)
add(id="lilygo-techo",category="HANDHELD",manufacturer="LilyGO",model="T-Echo",summary="nRF52840 handheld with SX1262 radio, e-paper screen and GPS",radio={"chip":"nRF52840 + SX1262","maxTxDbm":22},
    power={"volts":3.7,"listenMa":9,"txExtraMa":110,"gpsMa":25},firmware=MESH,tags=["nrf52","gps","e-paper"],links=LIL)
add(id="lilygo-tdeck",category="HANDHELD",manufacturer="LilyGO",model="T-Deck",summary="ESP32-S3 handheld with keyboard, colour screen and SX1262 radio",radio={"chip":"ESP32-S3 + SX1262","maxTxDbm":22},firmware=MESH,tags=["esp32","keyboard"],links=LIL)
add(id="lilygo-t3",category="DEVICE",manufacturer="LilyGO",model="T3 (LoRa32)",summary="ESP32 board with SX1276 radio and small OLED",radio={"chip":"ESP32 + SX1276","maxTxDbm":20},firmware=["Meshtastic"],tags=["esp32"],links=LIL)
add(id="lilygo-t3-s3",category="DEVICE",manufacturer="LilyGO",model="T3-S3",summary="ESP32-S3 board with LoRa radio (SX1262 on the common version) and small OLED",radio={"chip":"ESP32-S3 + SX1262","maxTxDbm":22},firmware=MESH,tags=["esp32"],links=LIL)
# Seeed
add(id="sensecap-t1000e",category="HANDHELD",manufacturer="Seeed Studio",model="SenseCAP T1000-E",summary="Card-sized tracker: nRF52840 with LR1110 radio and GNSS",radio={"chip":"nRF52840 + LR1110","maxTxDbm":22},
    power={"volts":3.7,"listenMa":8,"txExtraMa":110,"gpsMa":20},firmware=MESH,tags=["nrf52","gps","tracker"],links=SEE)
add(id="seeed-xiao-nrf52-wio-sx1262",category="DEV_BOARD",manufacturer="Seeed Studio",model="XIAO nRF52840 + Wio-SX1262",summary="Tiny nRF52840 board with a plug-on SX1262 radio",radio={"chip":"nRF52840 + SX1262","maxTxDbm":22},
    power={"volts":3.7,"listenMa":8,"txExtraMa":110},firmware=MESH,tags=["nrf52"],links=SEE)
# Station G2
add(id="station-g2",category="DEVICE",manufacturer="B&Q Consulting",model="Station G2",summary="ESP32-S3 base station with an SX1262 radio and a power amplifier for high output",radio={"chip":"ESP32-S3 + SX1262 + PA"},firmware=["Meshtastic"],tags=["esp32","high-power"],
    notes="High output: check the maker's figure and your local power limit before planning with it.")
# Dev boards and transceivers
add(id="rpi-pico",category="DEV_BOARD",manufacturer="Raspberry Pi",model="Pico",summary="RP2040 microcontroller board (add a LoRa module)",sizeMm=[51,21],tags=["rp2040"],links=[{"label":"Raspberry Pi","url":"https://www.raspberrypi.com"}])
add(id="esp32-s3-devkitc",category="DEV_BOARD",manufacturer="Espressif",model="ESP32-S3-DevKitC-1",summary="ESP32-S3 development board (add a LoRa module)",tags=["esp32"],links=[{"label":"Espressif","url":"https://www.espressif.com"}])
add(id="nrf52840-dk",category="DEV_BOARD",manufacturer="Nordic Semiconductor",model="nRF52840 DK",summary="nRF52840 development kit (add a LoRa module)",tags=["nrf52"],links=[{"label":"Nordic","url":"https://www.nordicsemi.com"}])
add(id="generic-sx1262",category="TRANSCEIVER",manufacturer="Generic",model="SX1262 module",summary="Semtech SX1262 LoRa radio module, up to +22 dBm at the chip",radio={"chip":"SX1262","bandsMhz":["868","915"],"maxTxDbm":22})
add(id="generic-sx1276",category="TRANSCEIVER",manufacturer="Generic",model="SX1276 module",summary="Semtech SX1276 LoRa radio module, up to +20 dBm at the chip",radio={"chip":"SX1276","bandsMhz":["868","915"],"maxTxDbm":20})
add(id="generic-lr1110",category="TRANSCEIVER",manufacturer="Generic",model="LR1110 module",summary="Semtech LR1110 LoRa radio with GNSS and Wi-Fi scanning",radio={"chip":"LR1110","maxTxDbm":22})
# Antennas
for aid,model,g,kind,band in [("ant-stub-2","Stub antenna, about 2 dBi",2.0,"stub","915"),("ant-whip-3","Whip antenna, about 3 dBi",3.0,"whip","915"),
    ("ant-omni-5","Fibreglass omni, about 5.8 dBi",5.8,"fibreglass omni","915"),("ant-yagi-9","Yagi, about 9 dBi",9.0,"yagi","915")]:
    add(id=aid,category="ANTENNA",manufacturer="Generic",model=model,antenna={"gainDbi":g,"kind":kind,"bandMhz":band},notes="Typical gain for this kind; use the maker's figure for yours.")
# Cable
for c,label in [("RG174","RG-174"),("RG58","RG-58"),("LMR195","LMR-195"),("LMR240","LMR-240"),("LMR400","LMR-400"),("LMR600","LMR-600")]:
    add(id="coax-"+c.lower(),category="FEEDLINE",manufacturer="Generic",model=label+" cable",feedline={"coax":c,"metres":1},notes="Loss from the RF calculator's typical figures; set the length in the build.")
for cid,model in [("conn-sma","SMA connector or adapter"),("conn-n","N connector or adapter"),("conn-ufl-sma","U.FL to SMA pigtail")]:
    add(id=cid,category="CONNECTOR",manufacturer="Generic",model=model,notes="About 0.15 dB each, a typical figure.")
# Power
add(id="batt-18650-3000",category="BATTERY",manufacturer="Generic",model="18650 cell, 3000 mAh",battery={"mah":3000,"volts":3.6,"chemistry":"Li-ion"},sizeMm=[18,65,18])
add(id="batt-lipo-1200",category="BATTERY",manufacturer="Generic",model="LiPo pouch, 1200 mAh",battery={"mah":1200,"volts":3.7,"chemistry":"LiPo"})
add(id="batt-lipo-3200",category="BATTERY",manufacturer="Generic",model="LiPo pouch, 3200 mAh",battery={"mah":3200,"volts":3.7,"chemistry":"LiPo"})
add(id="batt-lifepo4-6000",category="BATTERY",manufacturer="Generic",model="LiFePO4, 6000 mAh",battery={"mah":6000,"volts":3.2,"chemistry":"LiFePO4"},notes="Needs a charger made for LiFePO4.")
for w,v in [(1,5),(2,6),(5,6),(10,6)]:
    add(id=f"solar-{w}w",category="SOLAR_PANEL",manufacturer="Generic",model=f"{w} W panel, {v} V",solar={"watts":w,"volts":v})
add(id="chg-board",category="CHARGER",manufacturer="Generic",model="Board's own charger",charger={"efficiency":0.6,"kind":"linear"},notes="A simple charger on the board; about 60 % of the panel's rated output reaches the battery.")
add(id="chg-mppt",category="CHARGER",manufacturer="Generic",model="Small MPPT charger",charger={"efficiency":0.75,"kind":"MPPT"},notes="About 75 % of the panel's rated output reaches the battery.")
# Enclosures and mounts
add(id="box-ip65-small",category="ENCLOSURE",manufacturer="Generic",model="Small IP65 box",sizeMm=[100,68,50],notes="A typical size; change it to your box.")
add(id="box-ip65-medium",category="ENCLOSURE",manufacturer="Generic",model="Medium IP65 box",sizeMm=[158,90,60],notes="A typical size; change it to your box.")
add(id="mount-pole-clamp",category="MOUNT",manufacturer="Generic",model="Pole clamp")
add(id="mount-tree-strap",category="MOUNT",manufacturer="Generic",model="Tree strap")
add(id="mount-wall-bracket",category="MOUNT",manufacturer="Generic",model="Wall bracket")
add(id="custom-pcb",category="CUSTOM",manufacturer="",model="Custom PCB",summary="A placeholder for your own board; copy it into a hardware file and fill in your figures")
out={"format":"meshsurvey-hardware","version":1,"items":items}
s=json.dumps(out,indent=1,ensure_ascii=True)
assert '$' not in s and '"""' not in s
kt='''package meshsurvey.core.hardware

/**
 * The hardware catalog that comes with the app, in the same JSON format as user and pack files. Generated from well-known
 * public specs and, for WisBlock parts, the sizes and slots in the hardware pack's sidecars (no models or pictures). Only
 * well-known figures are filled in; the rest stays empty. Regenerate with tools/hardware/gen_catalog.py.
 */
object BuiltInHardware {
    val items: List<HwItem> by lazy { HwJson.parse(JSON, HwItem.BUILT_IN).items }

    const val JSON = """'''+s+'''"""
}
'''
open(os.path.join(os.path.dirname(os.path.abspath(__file__)),'../../core/src/commonMain/kotlin/meshsurvey/core/hardware/BuiltInHardware.kt'),'w').write(kt)
print(len(items),'items',len(s),'chars')

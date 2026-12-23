# RAK design review • MeshSurvey

**Can someone planning a field node see what each module contributes before buying anything?**

The demo follows a weather survey from a four-wire BME680 breakout to a RAK1906 on a RAK19007 base. The customer can inspect the GNSS board underneath, change the core, export a parts list and open RAK's store at each SKU. Every hardware link goes directly to its manufacturer.

## What we would like RAK to evaluate

| Review | Current state | Evidence requested |
|---|---|---|
| Visual identity | 126 RAK records and 121 distinct detail geometries | Current revision IDs, authorized front and rear photos, PCB color and silkscreen reference |
| Assembly | 100 placement candidates on RAK19007 | Mechanical sign-off for connector depth, posts and underside clearances |
| More bases | Six other bases are available for inspection | Socket coordinate frames and exclusion zones, especially RAK19003 and RAK19026 |
| Electrical checks | The recipes illustrate placement | Approved module combinations, reserved pins, buses, peak current and firmware constraints |
| Complete repeater | Three estimated Mini V2 layouts including a proxy RAK3401 are in Deployment.html | Authorized case, panel, antenna, gland and mounting CAD for a complete WisMesh Repeater Mini V2 |
| Store handoff | Direct per-SKU product pages | Revision and region mapping, lifecycle status and any replacements for retired parts |
| Distribution | Private technical review | Written scope for embedding meshes, thumbnails, logos and product imagery in the applications |

## Physical acceptance test

Start with RAK19007, RAK4631, RAK1906 and RAK12500. Photograph both sides next to a scale, compare the USB overhang, align the connectors and fasteners, check the underside position, and document the exact board revisions. Then test detection and telemetry on one named firmware build. Record physical, electrical and firmware results independently. Keep any untested combination visibly provisional.

## Useful references

- [RAK19007 base layout and size constraints](https://docs.rakwireless.com/product-categories/wisblock/rak19007/datasheet/)
- [RAK1906 BME680 module](https://store.rakwireless.com/products/rak1906-bme680-environment-sensor)
- [WisMesh Repeater Mini V2](https://store.rakwireless.com/products/wismesh-repeater-mini-v2)
- [Meshtastic telemetry documentation](https://meshtastic.org/docs/configuration/module/telemetry/)

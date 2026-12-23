// Re-packs a hardware pack's standard-tier models (Draco-compressed .glb) into the form MeshSurvey's own reader takes:
// positions only (the renderer works out flat normals itself), quantized to 14 bits (KHR_mesh_quantization) and
// compressed with EXT_meshopt_compression. Triangles, materials and node poses are kept as they are.
// Run by hand when a pack arrives, never by CI:
//   npm i @gltf-transform/core@4 @gltf-transform/extensions@4 @gltf-transform/functions@4 meshoptimizer draco3dgltf
//   node tools/hardware/standard-tier.mjs <folder with *-standard.glb> <output folder>
import { NodeIO } from '@gltf-transform/core';
import { ALL_EXTENSIONS, EXTMeshoptCompression } from '@gltf-transform/extensions';
import { quantize, prune, dedup } from '@gltf-transform/functions';
import { MeshoptEncoder } from 'meshoptimizer';
import draco3d from 'draco3dgltf';
import fs from 'node:fs';
import path from 'node:path';

const [src, out] = process.argv.slice(2);
if (!src || !out) { console.error('usage: standard-tier.mjs <in> <out>'); process.exit(2); }
await MeshoptEncoder.ready;
const io = new NodeIO().registerExtensions(ALL_EXTENSIONS).registerDependencies({
  'draco3d.decoder': await draco3d.createDecoderModule(), 'meshopt.encoder': MeshoptEncoder });
fs.mkdirSync(out, { recursive: true });
let inBytes = 0, outBytes = 0;
for (const f of fs.readdirSync(src).filter((f) => f.endsWith('-standard.glb')).sort()) {
  const doc = await io.read(path.join(src, f));
  let tris = 0;
  for (const mesh of doc.getRoot().listMeshes()) for (const prim of mesh.listPrimitives()) {
    for (const sem of prim.listSemantics()) if (sem !== 'POSITION') prim.setAttribute(sem, null);
    tris += (prim.getIndices()?.getCount() ?? prim.getAttribute('POSITION').getCount()) / 3;
  }
  for (const ext of doc.getRoot().listExtensionsUsed()) ext.dispose();
  await doc.transform(prune(), dedup(), quantize({ quantizePosition: 14, quantizeNormal: 8, quantizeTexcoord: 12 }));
  doc.createExtension(EXTMeshoptCompression).setRequired(true).setEncoderOptions({ method: EXTMeshoptCompression.EncoderMethod.QUANTIZE });
  const bytes = await io.writeBinary(doc);
  fs.writeFileSync(path.join(out, f), bytes);
  inBytes += fs.statSync(path.join(src, f)).size; outBytes += bytes.length;
  console.log(`${f}\t${tris}\t${bytes.length}`);
}
console.log(`total in ${inBytes} out ${outBytes}`);

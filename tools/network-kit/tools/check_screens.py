"""Geometry guard for deterministic, full in-app content captures. Requires Pillow + NumPy."""
from pathlib import Path
import numpy as np,sys,hashlib
from PIL import Image,ImageFilter
root=Path(__file__).resolve().parents[1]
ref=root/'reference'/'frames'
def measure(image,box):
 im=image.crop(box)
 # Sample the spatial distribution of colorful graph marks. Keep dark background from dominating.
 raw=np.asarray(im.convert('RGB'),dtype=float)
 chroma=raw.max(axis=2)-raw.min(axis=2)
 mask=((raw.max(axis=2)>110)&(chroma>42))
 rgb=raw*mask[:,:,None]
 small=Image.fromarray(rgb.astype('uint8')).filter(ImageFilter.GaussianBlur(4)).resize((70,48))
 vec=np.array(small,dtype=float).ravel()
 return vec/(np.linalg.norm(vec)+1e-9),mask.sum(),raw
def compare(a,b,phone):
 if a.size!=b.size:return False,'wrong content size'
 box=(8,175,404,710) if phone else (10,133,962,670)
 va,na,ra=measure(a,box);vb,nb,rb=measure(b,box)
 score=float(va@vb);ratio=nb/max(na,1)
 mae=np.mean(np.abs(ra-rb))
 # Check chrome independently from the graph area.
 areas=[(0,0,412,110),(0,755,412,892)] if phone else [(0,0,1280,70),(974,70,1280,800),(0,734,974,800)]
 def delta(r):
  def blur(im):return np.asarray(im.crop(r).convert('RGB').filter(ImageFilter.GaussianBlur(2)),dtype=float)
  return np.mean(np.abs(blur(a)-blur(b)))
 ui=max(map(delta,areas))
 return score>=.71 and .63<=ratio<=1.65 and mae<=25 and ui<=18, f'color map {score:.3f}, ink ratio {ratio:.2f}, graph error {mae:.1f}, UI error {ui:.1f}'
if __name__=='__main__':
 if len(sys.argv)!=2:sys.exit('Pass a directory containing six full content PNGs or --self-test.')
 test=sys.argv[1]=='--self-test'
 errors=[]
 for f in sorted(ref.glob('*.png')):
  a=Image.open(f)
  phone='phone' in f.stem
  if test:
   canvas=Image.open(root/'proof'/f.name)
   b=a.copy()
   b.paste(canvas,(0,111 if phone else 70))
   if compare(a,Image.new('RGB',a.size),phone)[0]:raise RuntimeError('Empty image passed')
   if compare(a,Image.open(ref/(('galaxy' if f.name.startswith('web') else 'web')+('-phone.png' if phone else '-windows.png'))),phone)[0]:raise RuntimeError('Wrong mode passed')
  else:
   candidate=Path(sys.argv[1])/f.name
   if not candidate.is_file():errors.append('Missing '+f.name);continue
   b=Image.open(candidate)
   if a.convert('RGB').tobytes()==b.convert('RGB').tobytes():errors.append('Exact reference copy '+f.name);continue
  passed,summary=compare(a,b,phone)
  print(f.name,summary)
  if not passed:errors.append(f.name)
 if errors:sys.exit('REVIEW REQUIRED '+', '.join(errors))
 print('Self-test only, native graphs composited into reference chrome. Blank and wrong-mode controls rejected.' if test else 'Visual smoke check passed. Inspect text and test all actions separately.')

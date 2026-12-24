from pathlib import Path
import re,sys,csv,collections
if sys.argv[2] not in ("baseline","candidate","fixed","repeat","tuned"): raise ValueError("unknown run")
folder=Path(sys.argv[1])/'ahead-field'/sys.argv[2]
w=Path((folder/'field.path').read_text().strip())
dest=Path('benchmarks/factories')
pauses=[]
for line in (w/'pauses.log').read_text(errors='replace').splitlines():
 m=re.search(r'\[([.0-9]+)s\].*Safepoint "([^"]+)".*Total: (\d+) ns',line)
 if m:
  end=round(float(m[1])*1000)
  pauses.append((end-int(m[3])/1e6,end,m[2]))
print('pauses',len(pauses))
samples=[]
for line in (w/'stalls.txt').read_text().splitlines():
 t,_,s=line.partition(' ')
 samples.append((int(t),s))
top=collections.Counter(s.split(' ')[0] for _,s in samples)
print('top',top.most_common(10))
def label(s):
 for name,rx in [('terrain',r'dev.rnr.ahead.Terrain|ahead\$'),('storage',r'FileDispatcherImpl|FileChannelImpl|FileInputStream|FileOutputStream|WindowsNativeDispatcher|RandomAccessFile|FileDescriptor|FileSystemProvider|ZipFile\.'),('physics',r'rapier|\.sable\.|SablePhysics'),('chunks',r'managedBlock|chunkmap|chunkserializer|getChunkFuture|ChunkStorage'),('threads',r'ForkJoin|CompletableFuture|LockSupport|\.park|Thread.sleep'),('create',r'com.simibubi.create\.'),('entities',r'Entity.tick|tickNonPassenger|tickBlockEntities|\.tickEntity')]:
  if re.search(rx,s,re.I):return name
 return 'other'
with (dest/(sys.argv[2]+'-latency.csv')).open('w',newline='') as out:
 writer=csv.writer(out,lineterminator='\n')
 names=['terrain','storage','physics','chunks','threads','create','entities','other']
 writer.writerow(['index','safepointMs','gcMs',*names,'kineticWait','beltWait'])
 for i,row in enumerate(csv.reader((dest/(sys.argv[2]+'.csv')).open())):
  ms,uptime,duration=map(int,row[5:8])
  dur=duration/1e6
  hits=[(max(0,min(b,uptime+dur)-max(a,uptime)),kind) for a,b,kind in pauses if a<uptime+dur and b>uptime]
  stacks=collections.Counter(label(s) for t,s in samples if ms<=t<=ms+dur+1)
  kinetic=sum('simulated$getExtraKineticsBlockPositions' in s and 'managedBlock' in s for t,s in samples if ms<=t<=ms+dur+1)
  belt=sum('BeltBlockEntity.initializeItemHandler' in s and 'managedBlock' in s for t,s in samples if ms<=t<=ms+dur+1)
  writer.writerow([i,round(sum(x for x,_ in hits),4),round(sum(x for x,k in hits if 'G1' in k or 'GC' in k or 'Collect' in k),4),*[stacks[n] for n in names],kinetic,belt])

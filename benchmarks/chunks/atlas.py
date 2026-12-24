"""Convert an offline list of [chunkX,chunkZ,{blockEntityId:count}] to optional overworld hints."""
import json,sys
from pathlib import Path

def atlas(data):
    result={}
    for x,z,counts in data:
        if type(x)!=int or type(z)!=int or max(abs(x),abs(z))>1875000:
            raise ValueError('invalid chunk coordinates')
        weight=sum(v for k,v in counts.items() if k.startswith('create:'))
        if weight>0:result[x,z]=min(4096,weight)
    if len(result)>100000:raise ValueError('atlas too large')
    return ''.join(f'{x}\t{z}\t{weight}\n' for (x,z),weight in result.items())

if __name__=='__main__':
    with Path(sys.argv[2]).open('x',encoding='utf-8') as f:
        f.write(atlas(json.loads(Path(sys.argv[1]).read_text())))

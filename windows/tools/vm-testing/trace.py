"""How evenly the strip moved, from a COMICLY_STRIP_TRACE file (fingers.ps1): trace.py <file>"""
import sys,statistics as st
# seconds, x, y, zoom, page in the middle, its lower edge
r=[tuple(map(float,l.split())) for l in open(sys.argv[1])]
seg=[];cur=[r[0]]
for a,b in zip(r,r[1:]):
    if b[0]-a[0]>0.12: seg.append(cur); cur=[]
    cur.append(b)
seg.append(cur)
for s in seg:
    if len(s)<15: continue
    zoom=max(x[3] for x in s)-min(x[3] for x in s)>.01
    d=[b[2]-a[2] for a,b in zip(s,s[1:])]; gaps=[(b[0]-a[0])*1000 for a,b in zip(s,s[1:])]
    if zoom:
        # a frame in which only the zoom or only the place moved, though both move all the time
        half=[]
        for k in range(1,len(s)-1):
            dz=abs(s[k][3]-s[k-1][3]); dy=abs(s[k][2]-s[k-1][2]); nz=abs(s[k+1][3]-s[k][3]); ny=abs(s[k+1][2]-s[k][2])
            if dz>1e-4 and dy<0.05 and ny>3: half.append(ny)
            elif dz<1e-5 and dy>3 and nz>1e-4: half.append(dy)
        print(f"PINCH {s[-1][0]-s[0][0]:4.2f} s, {len(s)} frames, WRONG PLACE in {len(half)} of them ({100*len(half)/len(s):.0f} %), off by {st.median(half) if half else 0:.0f} px (up to {max(half,default=0):.0f})")
    else:
        u=[]
        for k in range(3,len(d)-3):
            m=sum(d[k-3:k+4])/7
            if abs(m)>1.5: u.append(abs(d[k]-m)/abs(m))
        same=sum(abs(x)<0.05 for x in d)
        if u: print(f"scroll {s[-1][0]-s[0][0]:4.2f} s, {len(s)} frames, steps uneven by {100*st.mean(u):.0f} %, frame to frame median {st.median(gaps):.1f} ms, over 9 ms: {sum(g>9 for g in gaps)}, standing still: {same}")

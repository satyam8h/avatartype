#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""Kneser-Ney n-gram model: the yardstick for any context model. Run in $WORK after corpus.py."""
import collections,sys,math,time
D=0.75
class KN:
    def __init__(s,files,order=3,weights=None):
        s.o=order;s.c=[collections.defaultdict(collections.Counter) for _ in range(order+1)]
        for f,wt in files:
            for l in open(f):
                w=l.split()
                if not w: continue
                if w[0]!='<s>': w=['<pad>']+w
                w=['<pad>']*(order-2)+w
                for i in range(order-1,len(w)):
                    for n in range(1,order+1):
                        ctx=tuple(w[i-n+1:i]) ; s.c[n][ctx][w[i]]+=wt
        # continuation counts for lower orders
        s.cc=[None]*(order+1)
        for n in range(1,order):
            cc=collections.defaultdict(collections.Counter)
            for ctx,cnt in s.c[n+1].items():
                for w in cnt: cc[ctx[1:]][w]+=1
            s.cc[n]=cc
        s.tot={n:{ctx:sum(v.values()) for ctx,v in (s.c[n] if n==order else s.cc[n]).items()} for n in range(1,order+1)}
        s.top=[w for w,_ in s.cc[1][()].most_common(50)]
    def p(s,ctx,w,n=None):
        n=s.o if n is None else n
        if n==0: return 1/50000
        tab=s.c[n] if n==s.o else s.cc[n]; c=tuple(ctx[len(ctx)-n+1:]) if n>1 else ()
        cnt=tab.get(c)
        lower=s.p(ctx,w,n-1)
        if not cnt: return lower
        t=s.tot[n][c]; return max(cnt.get(w,0)-D,0)/t+D*len(cnt)/t*lower
    def best(s,ctx,k=3):
        cand=set(s.top)
        for n in range(2,s.o+1):
            c=tuple(ctx[len(ctx)-n+1:]); cnt=s.c[s.o].get(c) if n==s.o else s.cc[n].get(c)
            if cnt: cand.update(w for w,_ in cnt.most_common(40))
        cand.discard('<pad>');cand.discard('<s>')
        return sorted(cand,key=lambda w:-s.p(ctx,w))[:k]
def evaluate(m,f):
    n=t1=t3=0;ll=0
    for l in open(f):
        w=l.split();ctx=['<pad>']*(m.o-2)+['<s>']
        for i in range(1,len(w)):
            if i>1:
                b=m.best(ctx);n+=1;t1+=b[0]==w[i];t3+=w[i] in b
            ll+=math.log(m.p(ctx,w[i]));ctx.append(w[i])
    return f'top1 {100*t1/n:.1f}% top3 {100*t3/n:.1f}%'
if __name__=="__main__":
    for lang,files in [('hi',[('hi_train.txt',1),('hi_phr.txt',3)]),('en',[('en_train.txt',1),('en_phr.txt',3)])]:
        for o in (3,4):
            t=time.time();m=KN(files,o);print(lang,o,evaluate(m,f'{lang}_eval.txt'),'%.0fs'%(time.time()-t),flush=True)

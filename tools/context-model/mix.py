#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""Mixes the neural model (nn.npz) with the 4-word n-gram and scores both. Run in $WORK."""
import numpy as np,kn,sys
z=np.load('nn.npz');E=z['E'];W1=z['W1'];b1=z['b1'];W2=z['W2'];b2=z['b2'];bo=z['bo'];vocab=list(z['vocab']);idx={w:i for i,w in enumerate(vocab)}
def nnp(ctx):
    c=(['<pad>']*6+ctx)[-6:];x=E[[idx.get(w,3) for w in c]].reshape(-1);h=np.maximum(x@W1+b1,0)@W2+b2;l=h@E.T+bo;l[:4]=-1e9;l-=l.max();p=np.exp(l);return p/p.sum()
def run(m,f,lams,lim=400):
    r={l:[0,0] for l in lams};n=0
    for k,line in enumerate(open(f)):
        if k>=lim: break
        w=line.split();ctx=['<pad>']*(m.o-2)+['<s>']
        for i in range(1,len(w)):
            if i>1:
                p=nnp(ctx[m.o-2:]);cand=set(m.best(ctx,40))|{vocab[j] for j in np.argsort(-p)[:40]};cand-={'<unk>','<c>','<s>','<pad>'}
                pk={c:m.p(ctx,c) for c in cand};n+=1
                for l in lams:
                    b=sorted(cand,key=lambda c:-(l*p[idx[c]] if c in idx else 0)-(1-l)*pk[c])[:3]
                    r[l][0]+=b[0]==w[i];r[l][1]+=w[i] in b
            ctx.append(w[i])
    return ' '.join(f'{l}:{100*a/n:.1f}/{100*b/n:.1f}' for l,(a,b) in r.items())
L=[0,0.3,0.5,0.7,1]
m=kn.KN([('hi_train.txt',1),('hi_phr.txt',3),('en_train.txt',1),('en_phr.txt',3)],4)
for f in ('en_eval.txt','hi_eval.txt','chat_eval.txt'): print(f,'top1/top3 by NN share',run(m,f,L),flush=True)

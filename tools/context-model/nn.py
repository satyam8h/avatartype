#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""Small neural next-word model (last 6 words, about 2 million numbers), numpy only. Run in $WORK after corpus.py.
One round takes about 18 minutes on two cores."""
import numpy as np,collections,random,time,sys,math,json
CTX=6;DIM=64;HID=512;V=16000
rng=np.random.default_rng(1)
def lines(f):
    for l in open(f):
        w=l.split()
        if w: yield w if w[0]=='<s>' else ['<c>']+w
cnt=collections.Counter()
for f,wt in [('en_train.txt',1),('hi_train.txt',3),('hi_phr.txt',20),('en_phr.txt',20)]:
    for w in lines(f): cnt.update(w[1:])
vocab=['<pad>','<s>','<c>','<unk>']+[w for w,_ in cnt.most_common(V-4)]
idx={w:i for i,w in enumerate(vocab)}
def encode(f):
    X=[];Y=[]
    for w in lines(f):
        ids=[0]*(CTX-1)+[idx.get(x,3) for x in w]
        for i in range(CTX,len(ids)):
            X.append(ids[i-CTX:i]);Y.append(ids[i])
    return np.array(X,np.int32).reshape(-1,CTX),np.array(Y,np.int32)
data={f:encode(f) for f in ['en_train.txt','hi_train.txt','hi_phr.txt','en_phr.txt']}
print({f:len(v[1]) for f,v in data.items()},flush=True)
E_=(rng.standard_normal((V,DIM))*0.1).astype(np.float32)
W1=(rng.standard_normal((CTX*DIM,HID))*np.sqrt(2/(CTX*DIM))).astype(np.float32);b1=np.zeros(HID,np.float32)
W2=(rng.standard_normal((HID,DIM))*np.sqrt(1/HID)).astype(np.float32);b2=np.zeros(DIM,np.float32)
bo=np.zeros(V,np.float32)
P=[E_,W1,b1,W2,b2,bo];M=[np.zeros_like(p) for p in P];S=[np.zeros_like(p) for p in P]
def forward(X):
    x=E_[X].reshape(len(X),-1);z=x@W1+b1;r=np.maximum(z,0);h=r@W2+b2;return x,z,r,h
def logits(h): return h@E_.T+bo
step=0
def train_epoch(lr,en_share=3_000_000,B=256):
    global step
    Xs=[];Ys=[]
    for f,(X,Y) in data.items():
        if f=='en_train.txt':
            k=rng.choice(len(Y),en_share,replace=False);X,Y=X[k],Y[k]
        rep={'hi_train.txt':2,'hi_phr.txt':10,'en_phr.txt':10}.get(f,1)
        Xs+= [X]*rep;Ys+=[Y]*rep
    X=np.concatenate(Xs);Y=np.concatenate(Ys);o=rng.permutation(len(Y));X,Y=X[o],Y[o]
    t=time.time();tl=0
    for s in range(0,len(Y)-B+1,B):
        xb,yb=X[s:s+B],Y[s:s+B]
        x,z,r,h=forward(xb);lg=logits(h);lg-=lg.max(1,keepdims=True);p=np.exp(lg);p/=p.sum(1,keepdims=True)
        tl+=-np.log(p[np.arange(B),yb]+1e-9).mean()
        p[np.arange(B),yb]-=1;p/=B
        gE=p.T@h;gbo=p.sum(0);dh=p@E_
        gW2=r.T@dh;gb2=dh.sum(0);dz=(dh@W2.T)*(z>0);gW1=x.T@dz;gb1=dz.sum(0);dx=(dz@W1.T).reshape(B,CTX,DIM)
        np.add.at(gE,xb.ravel(),dx.reshape(-1,DIM))
        step+=1
        for i,(pp,g) in enumerate(zip(P,[gE,gW1,gb1,gW2,gb2,gbo])):
            M[i]*=0.9;M[i]+=0.1*g;S[i]*=0.999;S[i]+=0.001*g*g
            pp-=lr*(M[i]/(1-0.9**step))/(np.sqrt(S[i]/(1-0.999**step))+1e-8)
        if (s//B)%4000==0: print(f'  {s/len(Y):.2f} loss {tl/((s//B)+1):.3f} {time.time()-t:.0f}s',flush=True)
def predict(ctxs):
    X=np.array([[idx.get(w,3) for w in c] for c in ctxs],np.int32);_,_,_,h=forward(X);return logits(h)
def evaluate(f):
    n=t1=t3=0;ctxs=[];tg=[]
    for w in lines(f):
        ids=['<pad>']*(CTX-1)+w
        for i in range(CTX+1,len(ids)): ctxs.append(ids[i-CTX:i]);tg.append(ids[i])
    lg=predict(ctxs);lg[:,:4]=-1e9
    top=np.argsort(-lg,1)[:,:3]
    for t,row in zip(tg,top):
        n+=1;c=[vocab[j] for j in row];t1+=c[0]==t;t3+=t in c
    return f'top1 {100*t1/n:.1f}% top3 {100*t3/n:.1f}%'
if __name__=='__main__':
    for ep,lr in enumerate([2e-3,2e-3,1e-3,5e-4,2.5e-4]):
        train_epoch(lr);print('epoch',ep,'en',evaluate('en_eval.txt'),'| hi',evaluate('hi_eval.txt'),flush=True)
        np.savez('nn.npz',E=E_,W1=W1,b1=b1,W2=W2,b2=b2,bo=bo,vocab=np.array(vocab))

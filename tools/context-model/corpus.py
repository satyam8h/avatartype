#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""Writes training and test texts for the context-model test (same data and split as tools/nextword)."""
import sys,random,collections,os,re
os.chdir(os.environ.get('WORK','/tmp/context-model'))
import importlib.util
sp=importlib.util.spec_from_file_location('nwbuild',os.path.join(os.path.dirname(os.path.abspath(__file__)),'..','nextword','build.py'));b=importlib.util.module_from_spec(sp);sp.loader.exec_module(b)
alias=b.spellings()
def dump(name,sources,al=False):
    n=0
    with open(name,'w') as f:
        for src,w in sources:
            for text in src:
                for s in b.sentences(text if isinstance(text,str) else text[0]):
                    if al: s=[alias.get(x,x) for x in s]
                    f.write(' '.join(s)+'\n');n+=1
    print(name,n)
dump('en_train.txt',[(b.persona("Synthetic-Persona-Chat_train.csv"),1),(b.persona("New-Persona-New-Conversations.csv"),1),(b.taskmaster(),1)])
dump('en_dev.txt',[(b.persona("Synthetic-Persona-Chat_valid.csv"),1)])
dump('en_test.txt',[(b.persona("Synthetic-Persona-Chat_test.csv"),1)])
dump('hi_train.txt',[(b.hinglish_top("Human Annotated Data/train.tsv"),1),(b.hinglish_top("Synthetically Generated Data/train.tsv"),1)],True)
dump('hi_dev.txt',[(b.hinglish_top("Human Annotated Data/validation.tsv"),1)],True)
dump('hi_test.txt',[(b.hinglish_top("Human Annotated Data/test.tsv"),1)],True)
dump('hi_phr.txt',[(b.phrases("hinglish-phrases.txt"),1)],True)
dump('en_phr.txt',[(b.phrases("english-phrases.txt"),1)])

# Test sentences: 1200 per language from the test parts, and the chat messages of the scoreboard (never trained on).
random.seed(7)
for l in ('en','hi'):
    s=[x for x in open(f'{l}_test.txt') if x.startswith('<s> ') and len(x.split())>4]
    random.shuffle(s); open(f'{l}_eval.txt','w').writelines(s[:1200])
out=[]
for line in open(os.path.join(os.path.dirname(os.path.abspath(__file__)),'..','scoreboard','data','chat-messages.txt')):
    if line.startswith('#'): continue
    for s in b.sentences(line):
        if s[0]=='<s>' and len(s)>3: out.append(' '.join(alias.get(x,x) for x in s)+'\n')
open('chat_eval.txt','w').writelines(out)

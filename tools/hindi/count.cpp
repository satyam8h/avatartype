// Copyright (C) 2026 The Avatartype authors. All rights reserved.
//
// stdin: UTF-8 text. Counts Devanagari words and pairs; conversational sentences separately. Repeated lines count once.
#include <bits/stdc++.h>
using namespace std;
typedef uint64_t U;
int main(){
 ios::sync_with_stdio(false);
 unordered_map<string,int> id; vector<string> w; vector<U> all,conv; id.reserve(4000000);
 unordered_set<U> seen; seen.reserve(20000000);
 unordered_map<U,unsigned> big,bigc; big.reserve(30000000);
 static const char* marks[]={"मैं","मैंने","मुझे","मेरा","मेरी","मेरे","हूँ","हूं","तुम","तुम्हें","तुम्हारा","तुम्हारी","तुम्हारे","तू","तेरा","तेरी","तेरे","तुझे","तुमने","यार","मुझसे","मुझको","तुमसे"};
 unordered_set<string> mk(begin(marks),end(marks));
 string line; vector<int> s; bool c=false; U nl=0,ns=0,nc=0;
 auto flush=[&](){ if(s.size()){ns++; nc+=c; for(int x:s){all[x]++; if(c)conv[x]++;}
   for(size_t i=0;i<=s.size();i++){U a=i?s[i-1]+1:0,b=i<s.size()?s[i]+1:0; if(!b)continue; if(all[s[i]]<20&&all[s[i]]>0&&ns>2000000)continue; U k=a<<32|b; big[k]++; if(c)bigc[k]++;}
   if(big.size()>45000000){for(auto it=big.begin();it!=big.end();)it=it->second<2?big.erase(it):next(it);} }
   s.clear(); c=false;};
 while(getline(cin,line)){
  U h=hash<string>()(line); if(!seen.insert(h).second)continue; nl++;
  string cur; auto endw=[&](){ if(cur.empty())return; auto it=id.find(cur); int k; if(it==id.end()){k=w.size(); id.emplace(cur,k); w.push_back(cur); all.push_back(0); conv.push_back(0);} else k=it->second; s.push_back(k); if(mk.count(cur))c=true; cur.clear(); };
  for(size_t i=0;i<line.size();){ unsigned char b=line[i]; int n=b<0x80?1:b<0xE0?2:b<0xF0?3:4; if(i+n>line.size())break;
   unsigned cp=n==1?b:n==3?((b&15)<<12|(line[i+1]&63)<<6|(line[i+2]&63)):0;
   if(cp==0x200C||cp==0x200D){i+=n;continue;}
   if((cp>=0x900&&cp<=0x963)||(cp>=0x970&&cp<=0x97F)){ 
     // precomposed nukta letters -> base + nukta
     static const unsigned base[]={0x915,0x916,0x917,0x91C,0x921,0x922,0x92B,0x92F};
     auto put=[&](unsigned x){cur+=char(0xE0|x>>12);cur+=char(0x80|(x>>6&63));cur+=char(0x80|(x&63));};
     if(cp>=0x958&&cp<=0x95F){put(base[cp-0x958]);put(0x93C);} else put(cp);
   } else { endw(); if(cp==0x964||cp==0x965||cp=='?'||cp=='!'||cp=='.'||cp=='"'||cp==0x201C||cp==0x201D||cp==0x2018||cp==0x2019) flush(); else if(cp!=' '&&cp!='-'&&cp!=',') {/* digits and latin words break the pair */ if(isalnum((int)cp<128?cp:0)) flush();} }
   i+=n; }
  endw(); flush();
 }
 cerr<<nl<<" lines "<<ns<<" sentences "<<nc<<" conversational "<<w.size()<<" words "<<big.size()<<" pairs\n";
 {ofstream f("uni.tsv"); for(size_t i=0;i<w.size();i++) if(all[i]>=5) f<<w[i]<<'\t'<<all[i]<<'\t'<<conv[i]<<'\n';}
 {ofstream f("bi.tsv"); for(auto&p:big) if(p.second>=5){U a=p.first>>32,b=p.first&0xffffffff; if(all[b-1]<50||(a&&all[a-1]<50))continue; auto q=bigc.find(p.first); f<<(a?w[a-1]:"^")<<'\t'<<w[b-1]<<'\t'<<p.second<<'\t'<<(q==bigc.end()?0:q->second)<<'\n';}}
}

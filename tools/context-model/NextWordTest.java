/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;
import java.io.*;import java.nio.file.*;import java.util.*;
/** Next-word and typo-in-context scores of the engine as it is in the app. Usage: NextWordTest DICT_DIR en,hi,chat */
public final class NextWordTest {
  static final String[] ROWS={"qwertyuiop","asdfghjkl","zxcvbnm"};
  static char nb(char c,Random r){List<Character> n=new ArrayList<>();for(int i=0;i<3;i++){int k=ROWS[i].indexOf(c);if(k<0)continue;int[][] a={{i,k-1},{i,k+1},{i-1,k},{i-1,k+1},{i+1,k-1},{i+1,k}};for(int[] p:a)if(p[0]>=0&&p[0]<3&&p[1]>=0&&p[1]<ROWS[p[0]].length())n.add(ROWS[p[0]].charAt(p[1]));}return n.isEmpty()?c:n.get(r.nextInt(n.size()));}
  static String typo(String w,Random r){int i=r.nextInt(w.length());switch(r.nextInt(3)){case 0:return w.substring(0,i)+nb(w.charAt(i),r)+w.substring(i+1);case 1:return i==0?w.substring(0,1)+nb(w.charAt(0),r)+w.substring(1):w.substring(0,i)+w.substring(i+1);default:return w.substring(0,i+1)+nb(w.charAt(i),r)+w.substring(i+1);}}
  public static void main(String[] a)throws Exception{
    File d=new File(a[0]);SuggestionEngine e=SuggestionEngine.open(new File(d,"main_en.dict"),new File(d,"hinglish.dict"),new File(d,"hinglish_spellings.dict"),new File(d,"names.dict"),new File(d,"short_forms.dict"),new File(d,"next_words.bin"),Locale.ENGLISH);
    for(int f=2;f<a.length;f++)if(a[f].contains("=")){String[] kv=a[f].split("=");java.lang.reflect.Field fl;try{fl=SuggestionEngine.class.getDeclaredField(kv[0]);}catch(NoSuchFieldException x){fl=StarterPairs.class.getDeclaredField(kv[0]);}fl.setAccessible(true);if(fl.getType()==int.class)fl.setInt(null,Integer.parseInt(kv[1]));else fl.setDouble(null,Double.parseDouble(kv[1]));}
    for(String lang:a[1].split(",")){
      int n=0,top3=0,top1=0,ty=0,tyFix=0,tyFix0=0;long t=0;Random r=new Random(5);
      for(String line:Files.readAllLines(Path.of(System.getenv().getOrDefault("WORK","/tmp/context-model")+"/"+lang+"_eval.txt"))){
        String[] w=line.trim().split(" ");StringBuilder b=new StringBuilder();
        for(int i=1;i<w.length;i++){
          String before=b.toString();
          if(i>1){long t0=System.nanoTime();List<SuggestionEngine.Candidate> c=e.suggest("",before,3,true).candidates;t+=System.nanoTime()-t0;n++;
            for(int k=0;k<c.size();k++)if(c.get(k).word.equalsIgnoreCase(w[i])){top3++;if(k==0)top1++;}}
          if(w[i].matches("[a-z]{3,}")&&e.isValidWord(w[i])){String tp=typo(w[i],r);if(!e.isValidWord(tp)){ty++;
            List<SuggestionEngine.Candidate> c=e.suggest(tp,before,3,true).candidates;if(!c.isEmpty()&&c.get(0).word.equalsIgnoreCase(w[i]))tyFix++;
            c=e.suggest(tp,"",3,true).candidates;if(!c.isEmpty()&&c.get(0).word.equalsIgnoreCase(w[i]))tyFix0++;}}
          b.append(w[i]).append(' ');}}
      System.out.printf("%s next word: top1 %.1f%% top3 %.1f%% (%d) | typo fixed first: with context %.1f%%, without %.1f%% (%d) | %.2f ms%n",lang,100.0*top1/n,100.0*top3/n,n,100.0*tyFix/ty,100.0*tyFix0/ty,ty,t/1e6/n);}
    e.close();}}

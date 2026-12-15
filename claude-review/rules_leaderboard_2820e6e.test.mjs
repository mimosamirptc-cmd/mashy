import { describe, it, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import { initializeTestEnvironment, assertSucceeds, assertFails } from "@firebase/rules-unit-testing";
import { doc, setDoc, getDoc, getDocs, deleteDoc, updateDoc, collection, query, where, orderBy, limit, Timestamp, serverTimestamp } from "firebase/firestore";
let env; const A="alice",B="bob";
before(async()=>{ env=await initializeTestEnvironment({projectId:"mashy-lb",firestore:{rules:readFileSync(new URL("../firestore.rules",import.meta.url),"utf8"),host:"127.0.0.1",port:8080}}); });
after(async()=>env.cleanup()); beforeEach(async()=>env.clearFirestore());
const db=u=>env.authenticatedContext(u).firestore();
const row=(o={})=>({name:"Alice",city:"Giza",avatarIndex:-1,level:3,dayKey:"2026-12-15",dailySteps:8000,weekKey:"2026-12-13",weeklySteps:20000,monthKey:"2026-12",monthlySteps:90000,updatedAt:serverTimestamp(),...o});
const put=(u,id,d)=>setDoc(doc(db(u),"leaderboard",id),d);
describe("leaderboard",()=>{
  it("owner opt-in write + update", async()=>{ await assertSucceeds(put(A,A,row())); await assertSucceeds(put(A,A,row({dailySteps:9000}))); });
  it("write someone else's row DENIED", async()=>{ await assertFails(put(B,A,row())); });
  it("signed-out read/write DENIED", async()=>{ await env.withSecurityRulesDisabled(c=>setDoc(doc(c.firestore(),"leaderboard",A),{...row(),updatedAt:Timestamp.now()})); await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(),"leaderboard",A))); });
  it("missing / extra field DENIED", async()=>{ const r=row(); delete r.city; await assertFails(put(A,A,r)); await assertFails(put(A,A,row({uid:A}))); await assertFails(put(A,A,row({lat:30}))); });
  it("bounds DENIED: daily>200k, negative, weekly>1M, monthly>3M, level 0, avatar 101, name empty/121, city 81", async()=>{
    for (const o of [{dailySteps:200001},{dailySteps:-1},{weeklySteps:1000001},{monthlySteps:3000001},{level:0},{avatarIndex:101},{name:""},{name:"x".repeat(121)},{city:"x".repeat(81)},{dailySteps:"8000"}]) await assertFails(put(A,A,row(o)));
  });
  it("bad keys DENIED", async()=>{ for (const o of [{dayKey:"15-12-2026"},{monthKey:"2026-12-01"},{weekKey:"x"}]) await assertFails(put(A,A,row(o))); });
  it("future updatedAt DENIED", async()=>{ await assertFails(put(A,A,row({updatedAt:Timestamp.fromMillis(Date.now()+3600000)}))); });
  it("owner delete OK, other delete DENIED", async()=>{ await put(A,A,row()); await assertFails(deleteDoc(doc(db(B),"leaderboard",A))); await assertSucceeds(deleteDoc(doc(db(A),"leaderboard",A))); });
  it("app query (key==, order desc, limit 50) OK; no limit / 51 DENIED", async()=>{ await put(A,A,row()); const c=collection(db(B),"leaderboard"); await assertSucceeds(getDocs(query(c,where("dayKey","==","2026-12-15"),orderBy("dailySteps","desc"),limit(50)))); await assertFails(getDocs(query(c,where("dayKey","==","2026-12-15")))); await assertFails(getDocs(query(c,limit(51)))); });
  it("NOTE: name not bound to profile (any name accepted)", async()=>{ await assertSucceeds(put(A,A,row({name:"Mashy Support"}))); });
  it("NOTE: steps self-reported (any value within bounds accepted)", async()=>{ await assertSucceeds(put(A,A,row({dailySteps:200000}))); });
});

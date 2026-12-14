import { describe, it, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import { initializeTestEnvironment, assertSucceeds, assertFails } from "@firebase/rules-unit-testing";
import { doc, setDoc, writeBatch, runTransaction, Timestamp } from "firebase/firestore";
let env; const A="alice",B="bob",C="carol";
before(async()=>{ env=await initializeTestEnvironment({projectId:"mashy-m",firestore:{rules:readFileSync(new URL("../firestore.rules",import.meta.url),"utf8"),host:"127.0.0.1",port:8080}}); });
after(async()=>env.cleanup()); beforeEach(async()=>env.clearFirestore());
const seed=async(p,d)=>env.withSecurityRulesDisabled(async c=>setDoc(doc(c.firestore(),...p),d));
const EXP=Timestamp.fromMillis(Date.now()+30*60000), DEL=Timestamp.fromMillis(Date.now()+30*60000+7*86400000);
const open=(uid,name,created,gh="stq4y7")=>({creatorUid:uid,creatorName:name,creatorCity:"Giza",kind:"NOW",date:"2026-12-14",time:"05:00",area:"",durationMin:45,rangeKm:3,status:"OPEN",accepterUid:"",accepterName:"",createdAt:created,geohash6:gh,geohash5:gh.slice(0,5),district:"Dokki",districtSource:"geocoder",expiresAt:EXP,plannedAt:null,schemaVersion:2,deleteAt:DEL});
async function claim(db, me, mine, other){
  return runTransaction(db, async tx=>{
    const o=await tx.get(doc(db,"walkRequests",other)); const m=await tx.get(doc(db,"walkRequests",mine));
    tx.set(doc(db,"walkRequests",other,"private","match"),{acceptorDistrict:"Dokki",approxDistanceKm:0.5,deleteAt:o.data().deleteAt});
    tx.update(doc(db,"walkRequests",other),{status:"ACCEPTED",accepterUid:me,accepterName:"Bob"});
    tx.update(doc(db,"walkRequests",mine),{status:"CANCELLED"});
  });
}
describe("mutual claim (exact client writes)",()=>{
  it("later creator claims earlier request + cancels own", async()=>{
    await seed(["walkRequests","rA"],open(A,"Alice",1000)); await seed(["walkRequests","rB"],open(B,"Bob",2000));
    await assertSucceeds(claim(env.authenticatedContext(B).firestore(),B,"rB","rA"));
  });
  it("blocked pair denied (A blocked B)", async()=>{
    await seed(["walkRequests","rA"],open(A,"Alice",1000)); await seed(["walkRequests","rB"],open(B,"Bob",2000)); await seed(["profiles",A,"blocked",B],{createdAt:1});
    await assertFails(claim(env.authenticatedContext(B).firestore(),B,"rB","rA"));
  });
  it("cannot cancel someone else's request in the claim", async()=>{
    await seed(["walkRequests","rA"],open(A,"Alice",1000)); await seed(["walkRequests","rC"],open(C,"Carol",2000));
    await assertFails(claim(env.authenticatedContext(B).firestore(),B,"rC","rA"));
  });
  it("cannot claim already ACCEPTED", async()=>{
    const r=open(A,"Alice",1000); r.status="ACCEPTED"; r.accepterUid=C; r.accepterName="Carol";
    await seed(["walkRequests","rA"],r); await seed(["walkRequests","rB"],open(B,"Bob",2000));
    await assertFails(claim(env.authenticatedContext(B).firestore(),B,"rB","rA"));
  });
  it("partner cancel of ACCEPTED (discard sync) by accepter", async()=>{
    const r=open(A,"Alice",1000); r.status="ACCEPTED"; r.accepterUid=B; r.accepterName="Bob"; await seed(["walkRequests","rA"],r);
    const db=env.authenticatedContext(B).firestore();
    await assertSucceeds(runTransaction(db, async tx=>{ await tx.get(doc(db,"walkRequests","rA")); tx.update(doc(db,"walkRequests","rA"),{status:"CANCELLED"}); }));
  });
  it("complete then partner cancel is denied (terminal)", async()=>{
    const r=open(A,"Alice",1000); r.status="COMPLETED"; r.accepterUid=B; r.accepterName="Bob"; await seed(["walkRequests","rA"],r);
    const db=env.authenticatedContext(B).firestore();
    await assertFails(runTransaction(db, async tx=>{ await tx.get(doc(db,"walkRequests","rA")); tx.update(doc(db,"walkRequests","rA"),{status:"CANCELLED"}); }));
  });
});

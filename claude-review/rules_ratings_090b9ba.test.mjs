import { describe, it, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import { initializeTestEnvironment, assertSucceeds, assertFails } from "@firebase/rules-unit-testing";
import { doc, setDoc, getDoc, getDocs, deleteDoc, updateDoc, collection, Timestamp, serverTimestamp } from "firebase/firestore";
let env; const A="alice",B="bob",C="carol";
before(async()=>{ env=await initializeTestEnvironment({projectId:"mashy-rt",firestore:{rules:readFileSync(new URL("../firestore.rules",import.meta.url),"utf8"),host:"127.0.0.1",port:8080}}); });
after(async()=>env.cleanup()); beforeEach(async()=>env.clearFirestore());
const seed=async(p,d)=>env.withSecurityRulesDisabled(async c=>setDoc(doc(c.firestore(),...p),d));
const db=u=>env.authenticatedContext(u).firestore();
const req=(o={})=>({creatorUid:A,creatorName:"A",accepterUid:B,accepterName:"B",status:"COMPLETED",kind:"NOW",...o});
const rate=(o={})=>({raterUid:A,raterName:"Alice",requestId:"r1",stars:4,comment:"nice walk",createdAt:serverTimestamp(),...o});
const put=(u,rated,id,d)=>setDoc(doc(db(u),"profiles",rated,"ratings",id),d);
describe("ratings (new in 090b9ba)",()=>{
  it("creator rates accepter after COMPLETED", async()=>{ await seed(["walkRequests","r1"],req()); await assertSucceeds(put(A,B,"alice_r1",rate())); });
  it("accepter rates creator", async()=>{ await seed(["walkRequests","r1"],req()); await assertSucceeds(put(B,A,"bob_r1",rate({raterUid:B,raterName:"Bob"}))); });
  it("any signed-in user can read ratings; signed-out denied", async()=>{ await seed(["profiles",B,"ratings","alice_r1"],{raterUid:A,stars:4}); await assertSucceeds(getDocs(collection(db(C),"profiles",B,"ratings"))); await assertFails(getDocs(collection(env.unauthenticatedContext().firestore(),"profiles",B,"ratings"))); });
  it("outsider / self / ACCEPTED / OPEN / wrong id / dup / bad stars / 301-char comment / client createdAt denied", async()=>{
    await seed(["walkRequests","r1"],req());
    await assertFails(put(C,B,"carol_r1",rate({raterUid:C})));
    await assertFails(put(A,A,"alice_r1",rate()));
    await assertFails(put(A,B,"x",rate()));
    await assertFails(put(A,B,"alice_r1",rate({stars:6})));
    await assertFails(put(A,B,"alice_r1",rate({comment:"x".repeat(301)})));
    await assertFails(put(A,B,"alice_r1",rate({createdAt:Timestamp.now()})));
    await assertSucceeds(put(A,B,"alice_r1",rate()));
    await assertFails(put(A,B,"alice_r1",rate({stars:1})));
    for (const s of ["ACCEPTED","OPEN"]) { await seed(["walkRequests","r2"],req({status:s})); await assertFails(put(A,B,"alice_r2",rate({requestId:"r2"}))); }
  });
  it("GAP: blocked user can still post a public rating/comment about the blocker (block cancels the walk)", async()=>{
    await seed(["walkRequests","r1"],req({status:"CANCELLED"})); await seed(["profiles",A,"blocked",B],{createdAt:1});
    await assertSucceeds(put(B,A,"bob_r1",rate({raterUid:B,raterName:"Bob",stars:1,comment:"public comment after being blocked"})));
  });
  it("GAP: rating allowed on a CANCELLED walk (never walked together)", async()=>{ await seed(["walkRequests","r1"],req({status:"CANCELLED"})); await assertSucceeds(put(A,B,"alice_r1",rate())); });
  it("GAP: raterName is free text (impersonation possible)", async()=>{ await seed(["walkRequests","r1"],req()); await assertSucceeds(put(A,B,"alice_r1",rate({raterName:"Mashy Support"}))); });
  it("GAP: rated user cannot delete an abusive rating on own profile", async()=>{ await seed(["profiles",B,"ratings","alice_r1"],{raterUid:A,stars:1,comment:"x"}); await assertFails(deleteDoc(doc(db(B),"profiles",B,"ratings","alice_r1"))); });
  it("GAP: rater cannot delete own rating (account deletion cannot remove it)", async()=>{ await seed(["profiles",B,"ratings","alice_r1"],{raterUid:A,stars:1,comment:"x"}); await assertFails(deleteDoc(doc(db(A),"profiles",B,"ratings","alice_r1"))); await assertFails(updateDoc(doc(db(A),"profiles",B,"ratings","alice_r1"),{comment:""})); });
});
describe("directChats empty-read change",()=>{
  it("named participant reads non-existent chat + its messages (empty)", async()=>{ await assertSucceeds(getDoc(doc(db(A),"directChats","alice_bob"))); await assertSucceeds(getDocs(collection(db(B),"directChats","alice_bob","messages"))); });
  it("outsider denied on non-existent chat + messages", async()=>{ await assertFails(getDoc(doc(db(C),"directChats","alice_bob"))); await assertFails(getDocs(collection(db(C),"directChats","alice_bob","messages"))); });
  it("unsorted / 3-part / no-underscore id denied", async()=>{ await assertFails(getDoc(doc(db(A),"directChats","bob_alice"))); await assertFails(getDoc(doc(db(A),"directChats","alice_bob_x"))); await assertFails(getDoc(doc(db(A),"directChats","alice"))); });
  it("existing chat: outsider still denied even if id contains their uid? (id is the pair, so n/a) — existing chat participant read OK", async()=>{ await seed(["directChats","alice_bob"],{participantUids:[A,B]}); await assertSucceeds(getDoc(doc(db(A),"directChats","alice_bob"))); await assertFails(getDoc(doc(db(C),"directChats","alice_bob"))); });
  it("parent with participants not matching id: id-participant not in list denied", async()=>{ await seed(["directChats","alice_bob"],{participantUids:[A,C]}); await seed(["directChats","alice_bob","messages","m1"],{senderUid:A,text:"x"}); await assertFails(getDocs(collection(db(B),"directChats","alice_bob","messages"))); });
});

import { describe, it, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import { initializeTestEnvironment, assertSucceeds, assertFails } from "@firebase/rules-unit-testing";
import { doc, setDoc, getDoc, getDocs, deleteDoc, addDoc, collection, query, where, Timestamp } from "firebase/firestore";
let env; const A="alice",B="bob",C="carol";
before(async()=>{ env=await initializeTestEnvironment({projectId:"mashy-d",firestore:{rules:readFileSync(new URL("../firestore.rules",import.meta.url),"utf8"),host:"127.0.0.1",port:8080}}); });
after(async()=>env.cleanup()); beforeEach(async()=>env.clearFirestore());
const seed=async(p,d)=>env.withSecurityRulesDisabled(async c=>setDoc(doc(c.firestore(),...p),d));
const db=u=>env.authenticatedContext(u).firestore();
const cid="alice_bob"; const chat={participantUids:[A,B],updatedAt:Timestamp.now()};
const msg=(u,o={})=>({senderUid:u,senderName:u,text:"hi",time:Date.now(),deleteAt:Timestamp.fromMillis(Date.now()+29*86400000),...o});
describe("friends",()=>{
  it("owner add/read/remove", async()=>{ await assertSucceeds(setDoc(doc(db(A),"profiles",A,"friends",B),{createdAt:Timestamp.now()})); await assertSucceeds(getDocs(collection(db(A),"profiles",A,"friends"))); await assertSucceeds(deleteDoc(doc(db(A),"profiles",A,"friends",B))); });
  it("other cannot read/write", async()=>{ await seed(["profiles",A,"friends",B],{createdAt:Timestamp.now()}); await assertFails(getDocs(collection(db(B),"profiles",A,"friends"))); await assertFails(setDoc(doc(db(B),"profiles",A,"friends",C),{createdAt:Timestamp.now()})); });
  it("self-friend / extra field denied", async()=>{ await assertFails(setDoc(doc(db(A),"profiles",A,"friends",A),{createdAt:Timestamp.now()})); await assertFails(setDoc(doc(db(A),"profiles",A,"friends",B),{createdAt:Timestamp.now(),note:"x"})); });
});
describe("directChats (exact client writes)",()=>{
  it("A creates chat + sends; B reads", async()=>{ await assertSucceeds(setDoc(doc(db(A),"directChats",cid),chat)); await assertSucceeds(addDoc(collection(db(A),"directChats",cid,"messages"),msg(A))); await assertSucceeds(getDocs(collection(db(B),"directChats",cid,"messages"))); });
  it("B replies (set parent again + add)", async()=>{ await seed(["directChats",cid],chat); await assertSucceeds(setDoc(doc(db(B),"directChats",cid),chat)); await assertSucceeds(addDoc(collection(db(B),"directChats",cid,"messages"),msg(B))); });
  it("outsider cannot read or post", async()=>{ await seed(["directChats",cid],chat); await assertFails(getDoc(doc(db(C),"directChats",cid))); await assertFails(getDocs(collection(db(C),"directChats",cid,"messages"))); await assertFails(addDoc(collection(db(C),"directChats",cid,"messages"),msg(C))); });
  it("outsider cannot create chat for two others", async()=>{ await assertFails(setDoc(doc(db(C),"directChats",cid),chat)); });
  it("wrong id / unsorted denied", async()=>{ await assertFails(setDoc(doc(db(A),"directChats","bob_alice"),{participantUids:[B,A],updatedAt:Timestamp.now()})); await assertFails(setDoc(doc(db(A),"directChats","x"),chat)); });
  it("spoofed sender denied", async()=>{ await seed(["directChats",cid],chat); await assertFails(addDoc(collection(db(A),"directChats",cid,"messages"),msg(B))); });
  it("blocked either way denied", async()=>{ await seed(["directChats",cid],chat); await seed(["profiles",B,"blocked",A],{createdAt:1}); await assertFails(addDoc(collection(db(A),"directChats",cid,"messages"),msg(A))); await assertFails(addDoc(collection(db(B),"directChats",cid,"messages"),msg(B))); });
  it("deleteAt > 30d denied; missing denied", async()=>{ await seed(["directChats",cid],chat); await assertFails(addDoc(collection(db(A),"directChats",cid,"messages"),msg(A,{deleteAt:Timestamp.fromMillis(Date.now()+40*86400000)}))); const m=msg(A); delete m.deleteAt; await assertFails(addDoc(collection(db(A),"directChats",cid,"messages"),m)); });
  it("message edit/delete denied", async()=>{ await seed(["directChats",cid],chat); await seed(["directChats",cid,"messages","m1"],msg(A)); await assertFails(setDoc(doc(db(A),"directChats",cid,"messages","m1"),msg(A,{text:"edited"}))); await assertFails(deleteDoc(doc(db(A),"directChats",cid,"messages","m1"))); });
  it("inbox query array-contains me works", async()=>{ await seed(["directChats",cid],chat); const s=await assertSucceeds(getDocs(query(collection(db(B),"directChats"),where("participantUids","array-contains",B)))); if(s.size!==1) throw new Error(String(s.size)); });
  it("GAP: stranger with no prior contact can open a chat and message", async()=>{ await assertSucceeds(setDoc(doc(db(C),"directChats","alice_carol"),{participantUids:[A,C],updatedAt:Timestamp.now()})); await assertSucceeds(addDoc(collection(db(C),"directChats","alice_carol","messages"),msg(C))); });
});

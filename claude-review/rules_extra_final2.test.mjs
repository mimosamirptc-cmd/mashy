import { describe, it, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import { initializeTestEnvironment, assertSucceeds, assertFails } from "@firebase/rules-unit-testing";
import { doc, setDoc, updateDoc, deleteDoc, getDoc, getDocs, query, where, collection, addDoc, Timestamp, serverTimestamp, runTransaction } from "firebase/firestore";
let env;
const A="alice", B="bob", C="carol";
before(async()=>{ env=await initializeTestEnvironment({projectId:"mashy-x",firestore:{rules:readFileSync(new URL("../firestore.rules",import.meta.url),"utf8"),host:"127.0.0.1",port:8080}}); });
after(async()=>env.cleanup());
beforeEach(async()=>env.clearFirestore());
const seed=async(p,d)=>env.withSecurityRulesDisabled(async c=>setDoc(doc(c.firestore(),...p),d));
const req=(o={})=>({creatorUid:A,creatorName:"A",accepterUid:B,accepterName:"B",status:"ACCEPTED",...o});
const rep=(o={})=>({reporterUid:A,reportedUid:B,requestId:"r1",reason:"spam",createdAt:serverTimestamp(),...o});
describe("reports",()=>{
  it("valid report allowed", async()=>{ await assertSucceeds(addDoc(collection(env.authenticatedContext(A).firestore(),"reports"),rep())); });
  it("signed-out denied", async()=>{ await assertFails(addDoc(collection(env.unauthenticatedContext().firestore(),"reports"),rep())); });
  it("spoofed reporter denied", async()=>{ await assertFails(addDoc(collection(env.authenticatedContext(C).firestore(),"reports"),rep())); });
  it("self report denied", async()=>{ await assertFails(addDoc(collection(env.authenticatedContext(A).firestore(),"reports"),rep({reportedUid:A}))); });
  it("bad reason denied", async()=>{ await assertFails(addDoc(collection(env.authenticatedContext(A).firestore(),"reports"),rep({reason:"x"}))); });
  it("extra field denied", async()=>{ await assertFails(addDoc(collection(env.authenticatedContext(A).firestore(),"reports"),rep({text:"hi"}))); });
  it("client createdAt denied", async()=>{ await assertFails(addDoc(collection(env.authenticatedContext(A).firestore(),"reports"),rep({createdAt:Timestamp.now()}))); });
  it("read/update/delete denied", async()=>{
    await seed(["reports","x"],{reporterUid:A,reportedUid:B,requestId:"r1",reason:"spam",createdAt:Timestamp.now()});
    const db=env.authenticatedContext(A).firestore();
    await assertFails(getDoc(doc(db,"reports","x")));
    await assertFails(updateDoc(doc(db,"reports","x"),{reason:"other"}));
    await assertFails(deleteDoc(doc(db,"reports","x")));
  });
  it("GAP: report a stranger with an unrelated requestId is ALLOWED", async()=>{
    await assertSucceeds(addDoc(collection(env.authenticatedContext(C).firestore(),"reports"),rep({reporterUid:C,reportedUid:"anyone-uid",requestId:"not-a-real-request"})));
  });
  it("GAP: unbounded reportedUid length allowed", async()=>{
    await assertSucceeds(addDoc(collection(env.authenticatedContext(A).firestore(),"reports"),rep({reportedUid:"z".repeat(5000)})));
  });
  it("GAP: same reporter can file many reports (no dedupe)", async()=>{
    const db=env.authenticatedContext(A).firestore();
    for(let i=0;i<5;i++) await assertSucceeds(addDoc(collection(db,"reports"),rep()));
  });
});
describe("messages deleteAt",()=>{
  const msg=(o={})=>({senderUid:A,senderName:"A",text:"hi",time:Date.now(),...o});
  it("with timestamp deleteAt allowed", async()=>{ await seed(["walkRequests","r1"],req()); await assertSucceeds(addDoc(collection(env.authenticatedContext(A).firestore(),"walkRequests","r1","messages"),msg({deleteAt:Timestamp.fromMillis(Date.now()+86400000)}))); });
  it("string deleteAt denied", async()=>{ await seed(["walkRequests","r1"],req()); await assertFails(addDoc(collection(env.authenticatedContext(A).firestore(),"walkRequests","r1","messages"),msg({deleteAt:"x"}))); });
  it("GAP: deleteAt far future (100y) allowed", async()=>{ await seed(["walkRequests","r1"],req()); await assertSucceeds(addDoc(collection(env.authenticatedContext(A).firestore(),"walkRequests","r1","messages"),msg({deleteAt:Timestamp.fromMillis(Date.now()+100*365*86400000)}))); });
  it("without deleteAt still allowed (old clients)", async()=>{ await seed(["walkRequests","r1"],req()); await assertSucceeds(addDoc(collection(env.authenticatedContext(A).firestore(),"walkRequests","r1","messages"),msg())); });
});
describe("account deletion paths (as app does them)",()=>{
  it("owner lists + deletes blocked/private then profile", async()=>{
    await seed(["profiles",A],{name:"A"}); await seed(["profiles",A,"private","fcm"],{token:"t"}); await seed(["profiles",A,"blocked",B],{createdAt:1});
    const db=env.authenticatedContext(A).firestore();
    const bl=await assertSucceeds(getDocs(collection(db,"profiles",A,"blocked")));
    const pr=await assertSucceeds(getDocs(collection(db,"profiles",A,"private")));
    for(const d of [...bl.docs,...pr.docs]) await assertSucceeds(deleteDoc(d.ref));
    await assertSucceeds(deleteDoc(doc(db,"profiles",A)));
  });
  it("other user cannot delete A's profile", async()=>{ await seed(["profiles",A],{name:"A"}); await assertFails(deleteDoc(doc(env.authenticatedContext(B).firestore(),"profiles",A))); });
  it("query walkRequests creatorUid==me allowed (mixed statuses)", async()=>{
    await seed(["walkRequests","r1"],req({status:"COMPLETED"})); await seed(["walkRequests","r2"],req({status:"OPEN",accepterUid:"",accepterName:""}));
    await seed(["walkRequests","r3"],req({creatorUid:C,status:"CANCELLED"}));
    const s=await assertSucceeds(getDocs(query(collection(env.authenticatedContext(A).firestore(),"walkRequests"),where("creatorUid","==",A))));
    if(s.size!==2) throw new Error("size "+s.size);
  });
  it("query walkRequests accepterUid==me allowed", async()=>{
    await seed(["walkRequests","r1"],req({status:"COMPLETED"}));
    const s=await assertSucceeds(getDocs(query(collection(env.authenticatedContext(B).firestore(),"walkRequests"),where("accepterUid","==",B))));
    if(s.size!==1) throw new Error("size "+s.size);
  });
  it("walkRequest delete denied (retained)", async()=>{ await seed(["walkRequests","r1"],req({status:"COMPLETED"})); await assertFails(deleteDoc(doc(env.authenticatedContext(A).firestore(),"walkRequests","r1"))); });
  it("own message delete denied (retained)", async()=>{ await seed(["walkRequests","r1"],req()); await seed(["walkRequests","r1","messages","m1"],{senderUid:A,senderName:"A",text:"x",time:1}); await assertFails(deleteDoc(doc(env.authenticatedContext(A).firestore(),"walkRequests","r1","messages","m1"))); });
});

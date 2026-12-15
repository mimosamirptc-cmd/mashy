import { describe, it, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import { initializeTestEnvironment, assertSucceeds, assertFails } from "@firebase/rules-unit-testing";
import { doc, setDoc, getDoc, getDocs, deleteDoc, updateDoc, collection, collectionGroup, query, where, limit, Timestamp, serverTimestamp } from "firebase/firestore";
let env; const A="alice",B="bob",C="carol";
before(async()=>{ env=await initializeTestEnvironment({projectId:"mashy-r2",firestore:{rules:readFileSync(new URL("../firestore.rules",import.meta.url),"utf8"),host:"127.0.0.1",port:8080}}); });
after(async()=>env.cleanup());
beforeEach(async()=>{ await env.clearFirestore(); for (const [u,n] of [[A,"Alice"],[B,"Bob"],[C,"Carol"]]) await seed(["profiles",u],{name:n}); });
async function seed(p,d){ return env.withSecurityRulesDisabled(async c=>setDoc(doc(c.firestore(),...p),d)); }
const db=u=>env.authenticatedContext(u).firestore();
const req=(o={})=>({creatorUid:A,creatorName:"Alice",accepterUid:B,accepterName:"Bob",status:"COMPLETED",kind:"NOW",...o});
const rate=(o={})=>({raterUid:A,raterName:"Alice",requestId:"r1",stars:4,comment:"nice",createdAt:serverTimestamp(),...o});
const put=(u,rated,id,d)=>setDoc(doc(db(u),"profiles",rated,"ratings",id),d);
const seedRating=()=>seed(["profiles",B,"ratings","alice_r1"],{raterUid:A,raterName:"Alice",requestId:"r1",stars:1,comment:"bad",createdAt:Timestamp.now()});
const rep=(u,o={})=>({reporterUid:u,reportedUid:A,requestId:`${B}/alice_r1`,contextType:"rating",reason:"harassment",createdAt:serverTimestamp(),...o});
describe("B1 block gate",()=>{
  it("baseline: participant rates after COMPLETED", async()=>{ await seed(["walkRequests","r1"],req()); await assertSucceeds(put(A,B,"alice_r1",rate())); });
  it("rated user blocked rater: DENIED", async()=>{ await seed(["walkRequests","r1"],req({status:"CANCELLED"})); await seed(["profiles",B,"blocked",A],{createdAt:1}); await assertFails(put(A,B,"alice_r1",rate())); });
  it("rater blocked rated user: DENIED", async()=>{ await seed(["walkRequests","r1"],req()); await seed(["profiles",A,"blocked",B],{createdAt:1}); await assertFails(put(A,B,"alice_r1",rate())); });
});
describe("name binding / validity",()=>{
  it("raterName must equal own profile name", async()=>{ await seed(["walkRequests","r1"],req()); await assertFails(put(A,B,"alice_r1",rate({raterName:"Mashy Support"}))); });
  it("no profile: DENIED", async()=>{ await seed(["walkRequests","r1"],req()); await env.withSecurityRulesDisabled(async c=>deleteDoc(doc(c.firestore(),"profiles",A))); await assertFails(put(A,B,"alice_r1",rate())); });
  it("outsider / OPEN / ACCEPTED / dup DENIED", async()=>{ await seed(["walkRequests","r1"],req()); await assertFails(put(C,B,"carol_r1",rate({raterUid:C,raterName:"Carol"}))); await assertSucceeds(put(A,B,"alice_r1",rate())); await assertFails(put(A,B,"alice_r1",rate({stars:5}))); for (const s of ["OPEN","ACCEPTED"]) { await seed(["walkRequests","r2"],req({status:s})); await assertFails(put(A,B,"alice_r2",rate({requestId:"r2"}))); } });
  it("NOTE: CANCELLED walk still ratable (non-blocking)", async()=>{ await seed(["walkRequests","r1"],req({status:"CANCELLED"})); await assertSucceeds(put(A,B,"alice_r1",rate())); });
});
describe("B2 deletion",()=>{
  it("rater deletes own rating", async()=>{ await seedRating(); await assertSucceeds(deleteDoc(doc(db(A),"profiles",B,"ratings","alice_r1"))); });
  it("profile owner deletes rating on own profile", async()=>{ await seedRating(); await assertSucceeds(deleteDoc(doc(db(B),"profiles",B,"ratings","alice_r1"))); });
  it("third party delete DENIED; update DENIED for everyone", async()=>{ await seedRating(); await assertFails(deleteDoc(doc(db(C),"profiles",B,"ratings","alice_r1"))); for (const u of [A,B,C]) await assertFails(updateDoc(doc(db(u),"profiles",B,"ratings","alice_r1"),{comment:""})); });
  it("account deletion queries: owner lists own ratings (limit 50) and CG raterUid==me (limit 50)", async()=>{ await seedRating(); await assertSucceeds(getDocs(query(collection(db(B),"profiles",B,"ratings"),limit(50)))); const s=await assertSucceeds(getDocs(query(collectionGroup(db(A),"ratings"),where("raterUid","==",A),limit(50)))); if(s.size!==1) throw new Error("cg "+s.size); });
});
describe("read cap",()=>{
  it("profile list without limit / limit 51 DENIED; limit 50 OK; get OK", async()=>{ await seedRating(); const col=collection(db(C),"profiles",B,"ratings"); await assertFails(getDocs(col)); await assertFails(getDocs(query(col,limit(51)))); await assertSucceeds(getDocs(query(col,limit(50)))); await assertSucceeds(getDoc(doc(db(C),"profiles",B,"ratings","alice_r1"))); });
  it("signed-out read DENIED", async()=>{ await seedRating(); await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(),"profiles",B,"ratings","alice_r1"))); });
  it("NOTE: any signed-in user can CG-list ratings by any rater (limit 50, pageable)", async()=>{ await seedRating(); await assertSucceeds(getDocs(query(collectionGroup(db(C),"ratings"),where("raterUid","==",A),limit(50)))); await assertSucceeds(getDocs(query(collectionGroup(db(C),"ratings"),limit(50)))); });
});
describe("B3 rating report",()=>{
  it("any signed-in user reports a rating (author = reportedUid)", async()=>{ await seedRating(); await assertSucceeds(setDoc(doc(db(C),"reports",`carol_rating_${B}_alice_r1`),rep(C))); await assertSucceeds(setDoc(doc(db(B),"reports",`bob_rating_${B}_alice_r1`),rep(B))); });
  it("duplicate DENIED", async()=>{ await seedRating(); await assertSucceeds(setDoc(doc(db(C),"reports",`carol_rating_${B}_alice_r1`),rep(C))); await assertFails(setDoc(doc(db(C),"reports",`carol_rating_${B}_alice_r1`),rep(C,{reason:"spam"}))); });
  it("reportedUid not the author DENIED", async()=>{ await seedRating(); await assertFails(setDoc(doc(db(C),"reports",`carol_rating_${B}_alice_r1`),rep(C,{reportedUid:B}))); });
  it("non-existent rating DENIED", async()=>{ await assertFails(setDoc(doc(db(C),"reports",`carol_rating_${B}_alice_r1`),rep(C))); });
  it("wrong doc id / malformed requestId DENIED", async()=>{ await seedRating(); await assertFails(setDoc(doc(db(C),"reports","x"),rep(C))); await assertFails(setDoc(doc(db(C),"reports",`carol_rating_${B}_alice_r1`),rep(C,{requestId:"alice_r1"}))); });
  it("author reporting own rating DENIED; spoofed reporter DENIED; signed-out DENIED", async()=>{ await seedRating(); await assertFails(setDoc(doc(db(A),"reports",`alice_rating_${B}_alice_r1`),rep(A))); await assertFails(setDoc(doc(db(C),"reports",`bob_rating_${B}_alice_r1`),rep(B))); await assertFails(setDoc(doc(env.unauthenticatedContext().firestore(),"reports",`carol_rating_${B}_alice_r1`),rep(C))); });
  it("reports stay unreadable", async()=>{ await seedRating(); await setDoc(doc(db(C),"reports",`carol_rating_${B}_alice_r1`),rep(C)); await assertFails(getDoc(doc(db(C),"reports",`carol_rating_${B}_alice_r1`))); });
});

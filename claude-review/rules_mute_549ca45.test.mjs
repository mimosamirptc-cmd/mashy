import { describe, it, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import { initializeTestEnvironment, assertSucceeds, assertFails } from "@firebase/rules-unit-testing";
import { doc, setDoc, getDoc, Timestamp, serverTimestamp } from "firebase/firestore";
let env; const A="alice",B="bob";
before(async()=>{ env=await initializeTestEnvironment({projectId:"mashy-mu",firestore:{rules:readFileSync(new URL("../firestore.rules",import.meta.url),"utf8"),host:"127.0.0.1",port:8080}}); });
after(async()=>env.cleanup()); beforeEach(async()=>env.clearFirestore());
const db=u=>env.authenticatedContext(u).firestore();
const tok=(u)=>doc(db(u),"profiles",A,"private","token");
const base=(o={})=>({fcmToken:"t",updatedAt:serverTimestamp(),...o});
const all={notifChat:false,notifFriends:true,notifAchievements:true,notifWalks:true};
describe("private/token mute fields",()=>{
  it("owner writes token + 4 bools (create, merge-update)", async()=>{ await assertSucceeds(setDoc(tok(A),base(all))); await assertSucceeds(setDoc(tok(A),{updatedAt:serverTimestamp(),notifChat:true},{merge:true})); });
  it("legacy shape (token only) still allowed", async()=>{ await assertSucceeds(setDoc(tok(A),base())); });
  it("prefs-only merge without existing token (syncNotificationPrefs, no stored token)", async()=>{ await assertSucceeds(setDoc(tok(A),{updatedAt:serverTimestamp(),...all},{merge:true})); });
  it("non-bool mute value DENIED", async()=>{ for (const k of Object.keys(all)) await assertFails(setDoc(tok(A),base({[k]:"false"}))); });
  it("unknown extra field DENIED", async()=>{ await assertFails(setDoc(tok(A),base({notifEverything:false}))); });
  it("other user cannot read or write my token/prefs", async()=>{ await setDoc(tok(A),base(all)); await assertFails(getDoc(tok(B))); await assertFails(setDoc(tok(B),base({notifChat:true}),{merge:true})); });
});

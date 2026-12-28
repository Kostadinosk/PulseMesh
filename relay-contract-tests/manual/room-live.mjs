// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only
//
// Manual live check: two throwaway accounts join one realtime room and must receive each other's
// PM_CHANNEL_FRAME messages (what Hybrid presence relies on). It creates two accounts on the relay in
// RELAY_BASE_URL (default: the community relay). Delete them afterwards:
//   npx wrangler d1 execute pulsemesh_registry --remote --command "DELETE FROM users WHERE username LIKE 'zztest_%'"
// Needs Node 22+ (global WebSocket).
import crypto from "node:crypto";
const B=process.env.RELAY_BASE_URL||"https://pulsemesh-username-relay.pulsemesh.workers.dev";
const tag=crypto.randomBytes(4).toString("hex");
async function reg(name){
  const {publicKey,privateKey}=crypto.generateKeyPairSync("ec",{namedCurve:"P-256"});
  const pub=publicKey.export({type:"spki",format:"der"}).toString("base64");
  const token=crypto.randomBytes(24).toString("hex"), at=Date.now(), nodeId="0xTEST"+tag;
  const sig=crypto.sign("sha256",Buffer.from(`PM_CLAIM_V2|${name}|${nodeId}|${pub}|${at}`),privateKey).toString("base64");
  const r=await fetch(B+"/v1/users/claim",{method:"POST",body:JSON.stringify({username:name,nodeId,publicKeyBase64:pub,saltHex:"00",pinVault:"x",recoveryVault:"x",authVerifierHash:crypto.createHash("sha256").update("PM_AUTH_V2:"+token).digest("hex"),sig,claimedAt:at})});
  console.log("register",name,r.status,(await r.text()).slice(0,120));
  return {name,token};
}
const join=(u,room)=>new Promise((ok,no)=>{
  const w=new WebSocket(`${B.replace("https","wss")}/v1/realtime/ws?username=${u.name}&room=${room}&token=${u.token}`);
  w.got=[]; w.onmessage=e=>w.got.push(String(e.data)); w.onopen=()=>ok(w); w.onerror=()=>no(new Error("ws fail "+u.name));
});
const a=await reg("zztest_a_"+tag), b=await reg("zztest_b_"+tag);
try{
  const room="ch_pm3_test"+tag;
  const wa=await join(a,room), wb=await join(b,room);
  await new Promise(r=>setTimeout(r,800));
  wa.send(JSON.stringify({type:"PM_CHANNEL_FRAME",envelope:"from-A"}));
  wb.send(JSON.stringify({type:"PM_CHANNEL_FRAME",envelope:"from-B"}));
  await new Promise(r=>setTimeout(r,2500));
  console.log("B got A:",wb.got.some(m=>m.includes("from-A")),"| A got B:",wa.got.some(m=>m.includes("from-B")));
  wa.close(); wb.close();
}catch(e){console.log(e.message)}
console.log("NAMES",a.name,b.name);

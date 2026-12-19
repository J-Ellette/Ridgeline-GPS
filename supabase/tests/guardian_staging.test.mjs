import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";
import { ANN, db, call, one } from "./setup.mjs";
import { createStagingSweep } from "../staging/sweep.mjs";

const sql = file => readFileSync(new URL(file, import.meta.url),"utf8");

test("paired D1 and restricted Postgres reject wrong bindings before cleanup and review once", async t => {
  const mf = new Miniflare(convertV4MiniflareOptions({workers:[{name:"preview",modules:true,script:"export default {fetch(){return new Response(null,{status:404})}}", d1Databases:["ARCHIVE"]}]}));
  t.after(()=>mf.dispose());
  const archive = await mf.getD1Database("ARCHIVE");
  const pairId = randomUUID();
  await archive.exec(sql("../staging/archive.sql").trim());
  for (const statement of sql("../../website/guardian.sql").split(";").slice(0,4)) {
    await archive.prepare(statement.trim()).run();
  }
  await db.exec(sql("../staging/postgres.sql"));
  await db.query("insert into guardian_private.preview_stage values(true,$1)",[pairId]);
  await db.query("insert into guardian_private.entitlements values($1,now()+interval '1 day')",[ANN]);
  await call(ANN,"guardian_place_save",{place:randomUUID(),lat:44,lon:-121,miles:{WARNINGS:1},consent:true});
  await db.query("insert into guardian_private.warning_previews(user_id,report_id,deadline,place_ids) values($1,'expired',now()-interval '1 day',array[$2::uuid])",[ANN,randomUUID()]);
  const now = Date.now()+1000;
  const properties = {id:"test",event:"Fire Warning",senderName:"Exercise",messageType:"Alert",status:"Actual"};
  const geometry = {type:"Polygon",coordinates:[[[-122,43],[-120,43],[-120,45],[-122,45],[-122,43]]]};
  const seed = id => archive.prepare("INSERT INTO reports VALUES(?,?,?,?,?,?,?,?,?,?)")
    .bind(id,properties.event,"Exercise","Test","Alert","Severe",now,now+600000,now,
      JSON.stringify({properties:{...properties,id},geometry})).run();
  await seed("test");
  const sweep = createStagingSweep({postgres:db,archive,pairId},{clock:()=>now});
  await archive.prepare("INSERT INTO preview_stage VALUES(1,?)").bind(pairId).run();
  await assert.rejects(sweep(),/bindings/);
  await db.exec("set role guardian_preview_stage");
  try {
    await assert.rejects(one("select * from guardian_private.places"),/permission denied/);
    await archive.prepare("UPDATE preview_stage SET pair_id=?").bind(randomUUID()).run();
    await assert.rejects(sweep(),/bindings/);
    assert.equal(await one("select count(*)::int from guardian_private.warning_previews"),1);
    await archive.prepare("UPDATE preview_stage SET pair_id=?").bind(pairId).run();
    assert.deepEqual(await sweep(),{purged:1,scanned:1,incomplete:0,added:1,checked:1,reviewed:1,failed:0});
    await db.exec("delete from guardian_private.warning_previews");
    assert.equal((await sweep()).added,0);

    // Simulate loss of the worker after the insert commits but before review.
    // Results must survive replacing the worker without an in-memory cursor.
    await seed("recovery");
    const interrupted = {query(statement, args) {
      if (statement.includes("SELECT user_id AS owner")) throw Error("worker stopped");
      return db.query(statement,args);
    }};
    const start = (postgres=db) => createStagingSweep({postgres,archive,pairId},{clock:()=>now});
    await assert.rejects(start(interrupted)(),/worker stopped/);
    const pending = () => one("select count(*)::int from guardian_private.warning_previews where reviewed_at is null");
    assert.equal(await pending(),1);

    // Both workers see the same archive. One old and one new match must complete.
    // PGlite serializes SQL statements, so this checks overlapping sweeps only.
    await seed("overlap");
    const results = await Promise.all([start()(),start()()]);
    const total = key => results.reduce((sum,result)=>sum+result[key],0);
    assert.equal(total("added"),1);
    assert.equal(total("reviewed"),2);
    assert.equal(total("failed"),0);
    assert.equal(await pending(),0);
    assert.equal(await one("select count(*)::int from guardian_private.warning_previews where cardinality(place_ids)=0"),3);
    const replay = await start()();
    assert.equal(replay.added,0);
    assert.equal(replay.reviewed,0);
  } finally {
    await db.exec("reset role");
  }
});

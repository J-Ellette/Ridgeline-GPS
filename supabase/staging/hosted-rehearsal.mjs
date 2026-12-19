import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import { randomUUID } from "node:crypto";
import { access, readFile, readdir } from "node:fs/promises";
import { createRequire } from "node:module";
import { homedir } from "node:os";
import path from "node:path";
import { promisify } from "node:util";
import { fileURLToPath } from "node:url";
import { createStagingSweep } from "./sweep.mjs";
import { dispatchWarnings } from "../guardian-delivery.mjs";

const require = createRequire(new URL("../tests/package.json", import.meta.url));
const { Client } = require("pg");
const execute = promisify(execFile);
const project = "keyhxfiaaismncmfcvku";
const database = "ridgeline-guardian-stage";
const host = "aws-0-us-west-2.pooler.supabase.com";
const website = fileURLToPath(new URL("../../website/", import.meta.url));
const pair = "8a7d4ef5-82e6-437c-a417-6a3b851044b2";

function quote(value) {
  if (value === null || value === undefined) return "NULL";
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  if (typeof value === "string") return "'" + value.replaceAll("'", "''") + "'";
  throw Error("Unsupported staging SQL value");
}

async function wrangler() {
  if (process.env.WRANGLER_BIN) return process.env.WRANGLER_BIN;
  const fromWebsite = createRequire(new URL("../../website/package.json", import.meta.url));
  try { return fromWebsite.resolve("wrangler/bin/wrangler.js"); } catch { /* fall back to npm's offline cache */ }
  const cache = process.env.npm_config_cache || (process.platform === "win32" ?
    path.join(process.env.LOCALAPPDATA,"npm-cache") : path.join(homedir(),".npm"));
  const directory = path.join(cache,"_npx");
  for (const entry of await readdir(directory)) {
    const candidate = path.join(directory,entry,"node_modules","wrangler","bin","wrangler.js");
    try { await access(candidate); return candidate; } catch { /* another npm cache entry */ }
  }
  throw Error("Wrangler not found; set WRANGLER_BIN or install it in website");
}

async function remoteArchive() {
  const binary = await wrangler();
  async function run(sql) {
    const args = [binary,"d1","execute",database,"--remote","--command",sql,"--json"];
    const {stdout} = await execute(process.execPath,args,
      {cwd:website,maxBuffer:1024*1024,env:{...process.env,WRANGLER_HIDE_BANNER:"true"}});
    const output = JSON.parse(stdout);
    if (!output.every(item=>item.success)) throw Error("Staging D1 command failed");
    return output.at(-1);
  }
  return {
    prepare(sql) {
      function bound(...args) {
        let index = 0;
        const bound = sql.replace(/\?/g, () => {
          if (index >= args.length) throw Error("Missing staging SQL parameter");
          return quote(args[index++]);
        });
        if (index !== args.length) throw Error("Extra staging SQL parameter");
        return {
          first:async () => (await run(bound)).results?.[0] ?? null,
          all:async () => { const result = await run(bound); return {results:result.results ?? []}; },
          run:async () => { const result = await run(bound); return {meta:result.meta}; },
        };
      }
      return {
        first:async()=>bound().first(), all:async()=>bound().all(), run:async()=>bound().run(),
        bind:bound,
      };
    },
  };
}

function client() {
  return new Client({
    host, port:5432, database:"postgres", user:`postgres.${project}`,
    connectionTimeoutMillis:10000, ssl:{ca:readCertificate(), rejectUnauthorized:true},
  });
}

let certificate;
function readCertificate() {
  if (!certificate) throw Error("Supabase public CA must be loaded");
  return certificate;
}

async function restricted(db) {
  await db.query("set role guardian_preview_stage");
  assert.equal((await db.query("select current_user as role")).rows[0].role,"guardian_preview_stage");
}

async function seed(archive,id,now) {
  const properties = {id,event:"Fire Warning",senderName:"Synthetic staging exercise",messageType:"Alert",status:"Actual"};
  const geometry = {type:"Polygon",coordinates:[[[-122,43],[-120,43],[-120,45],[-122,45],[-122,43]]]};
  await archive.prepare("INSERT INTO reports VALUES(?,?,?,?,?,?,?,?,?,?)")
    .bind(id,properties.event,"Synthetic staging","Synthetic area","Alert","Severe",now,now+600000,now,
      JSON.stringify({properties,geometry})).run();
}

async function main() {
  assert.ok(process.argv.includes("--confirm-staging"),"Use --confirm-staging; this writes synthetic data only to isolated staging");
  assert.ok(process.env.PGPASSWORD,"Set PGPASSWORD for the isolated staging project");
  assert.ok(process.env.PGSSLROOTCERT,"Set PGSSLROOTCERT to the public Supabase CA certificate");
  certificate = await readFile(process.env.PGSSLROOTCERT);
  const archive = await remoteArchive(), admin = client(), a = client(), b = client();
  const user = randomUUID(), place = randomUUID(), prefix = `guardian-stage-${randomUUID()}`;
  const ids = [prefix+"-first",prefix+"-recovery",prefix+"-overlap"];
  const delivery = process.argv.includes("--delivery");
  let connected = false, seeded = false;
  try {
    await admin.connect(); connected = true;
    const identity = await admin.query("select current_database() as database, current_user as role");
    assert.deepEqual(identity.rows,[{database:"postgres",role:"postgres"}]);
    assert.equal((await admin.query("select pair_id from guardian_private.preview_stage where singleton")).rows[0]?.pair_id,pair);
    assert.equal((await archive.prepare("SELECT pair_id FROM preview_stage WHERE singleton=1").first()).pair_id,pair);
    assert.equal((await archive.prepare("SELECT count(*) AS n FROM reports").first()).n,0);
    assert.equal(Number((await admin.query("select count(*) as n from guardian_private.warning_previews")).rows[0].n),0);
    if (delivery) assert.equal(Number((await admin.query("select count(*) as n from guardian_private.warning_deliveries")).rows[0].n),0);
    await admin.query("insert into auth.users(id) values($1)",[user]);
    seeded = true;
    await admin.query("insert into guardian_private.entitlements values($1,now()+interval '1 day')",[user]);
    await admin.query("insert into guardian_private.places(user_id,place_id,latitude,longitude,radii,consent_at) values($1,$2,44,-121,'{\"WARNINGS\":1}'::jsonb,now()-interval '1 minute')",[user,place]);
    await a.connect(); await b.connect();
    await restricted(a); await restricted(b);
    await assert.rejects(a.query("select * from guardian_private.places"),/permission denied/);
    const wrong = createStagingSweep({postgres:a,archive,pairId:randomUUID()});
    await assert.rejects(wrong(),/bindings/);
    const now = Date.now();
    const options = {clock:delivery ? Date.now : ()=>now};
    const deliveryOptions = delivery ? {...options,delivery:{send:async()=>({outcome:"accepted",providerId:"synthetic-provider"})}} : options;
    const sweep = db => createStagingSweep({postgres:db,archive,pairId:pair},options);
    await seed(archive,ids[0],now);
    const first = delivery ? await createStagingSweep({postgres:a,archive,pairId:pair},deliveryOptions)() : await sweep(a)();
    assert.deepEqual([first.purged,first.scanned,first.incomplete,first.added,first.checked,first.reviewed,first.failed],[0,1,0,1,1,1,0]);
    if (delivery) {
      assert.equal(first.accepted,1,"synthetic provider acceptance count");
      const ledger=(await a.query("select state,provider_id,receipt_key from guardian_private.warning_deliveries where report_id=$1",[ids[0]])).rows[0];
      assert.equal(ledger.state,"accepted","hosted ledger state");
      await admin.query("begin");
      try {
        await admin.query("set local role authenticated");
        await admin.query("select set_config('request.jwt.claim.sub',$1,true)",[user]);
        assert.equal((await admin.query("select public.guardian_delivery_acknowledge($1,$2) as received",[ids[0],randomUUID()])).rows[0].received,false);
        assert.equal((await admin.query("select public.guardian_delivery_acknowledge($1,$2) as received",[ids[0],ledger.receipt_key])).rows[0].received,true);
        await admin.query("commit");
      } catch(error) { await admin.query("rollback"); throw error; }
      assert.equal((await a.query("select receipt_at is not null as received from guardian_private.warning_deliveries where report_id=$1",[ids[0]])).rows[0].received,true);
      assert.equal((await dispatchWarnings(a,{clock:Date.now,recheck:async c=>c,send:deliveryOptions.delivery.send})).attempted,0);
    }
    await seed(archive,ids[1],now);
    const interrupted = {query(statement,args) {
      if (statement.includes("SELECT user_id AS owner")) throw Error("worker stopped");
      return a.query(statement,args);
    }};
    await assert.rejects(createStagingSweep({postgres:interrupted,archive,pairId:pair},options)(),/worker stopped/);
    assert.equal(Number((await a.query("select count(*) as n from guardian_private.warning_previews where reviewed_at is null")).rows[0].n),1);
    await seed(archive,ids[2],now);
    const overlap = await Promise.all([sweep(a)(),sweep(b)()]);
    const total = name => overlap.reduce((sum,result)=>sum+result[name],0);
    assert.equal(total("added"),1);
    assert.equal(total("reviewed"),2);
    assert.equal(total("failed"),0);
    assert.equal(Number((await a.query("select count(*) as n from guardian_private.warning_previews where reviewed_at is null")).rows[0].n),0);
    assert.equal(Number((await a.query("select count(*) as n from guardian_private.warning_previews where cardinality(place_ids)=0")).rows[0].n),3);
    const replay = await sweep(b)();
    assert.equal(replay.added,0); assert.equal(replay.reviewed,0);
    console.log(JSON.stringify({paired:true,restricted:true,wrongPairRejected:true,recovered:1,overlappingAdded:total("added"),overlappingReviewed:total("reviewed"),replayAdded:replay.added,replayReviewed:replay.reviewed,failed:total("failed"),syntheticProviderAccepted:delivery}));
  } finally {
    try {
      if (connected) {
        if (seeded) await admin.query("delete from auth.users where id=$1",[user]);
        if (seeded) assert.equal(Number((await admin.query("select count(*) as n from guardian_private.warning_previews where user_id=$1",[user])).rows[0].n),0);
      }
      for (const id of ids) await archive.prepare("DELETE FROM reports WHERE id=?").bind(id).run();
      assert.equal((await archive.prepare("SELECT count(*) AS n FROM reports").first()).n,0);
    } finally {
      await Promise.allSettled([admin.end(),a.end(),b.end()]);
    }
  }
}

main().catch(error => { console.error(error.message); process.exitCode=1; });

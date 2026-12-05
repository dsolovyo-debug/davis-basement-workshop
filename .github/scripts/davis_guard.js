#!/usr/bin/env node
// Davis Basement safety guard (Claude, 2026-12-05, Dmitry's "same strategy" request).
// Runs inside "Sync from Google Drive" AFTER Drive files are copied and BEFORE anything
// is committed. If a check fails, the job stops and main (the live site) is unchanged.
//
// Checks:
//  1. Every inline <script> parses (node --check).
//  2. Fixes that must never regress are still present: wall-hotspot layer (.hs-stage),
//     three.js SRI hash, UTF-8-safe review-log decoding, in-app privacy + delete-data links.
//  3. Version is not lower than the version currently on main (no accidental rollback).
//  4. Every image the page references exists in images/.
//  5. Headless Chromium at desktop + phone size: no JavaScript errors, 3D canvas renders,
//     every tab opens, no broken images, no sideways scroll, wall boxes stay inside photos.
//
// Usage: node .github/scripts/davis_guard.js index.html [previous-index.html]
"use strict";
const fs = require("fs");
const os = require("os");
const path = require("path");
const { execFileSync } = require("child_process");
const { chromium } = require("playwright");

const htmlPath = path.resolve(process.argv[2] || "index.html");
const prevPath = process.argv[3] ? path.resolve(process.argv[3]) : null;
const root = path.dirname(htmlPath);
const html = fs.readFileSync(htmlPath, "utf8");
const failures = [];
const fail = (m) => { failures.push(m); console.log("FAIL: " + m); };
const pass = (m) => console.log("ok:   " + m);

// 1. inline scripts parse
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "davis-guard-"));
[...html.matchAll(/<script(?![^>]*\bsrc=)[^>]*>([\s\S]*?)<\/script>/gi)].forEach((m, i) => {
  const f = path.join(tmp, `inline${i}.js`);
  fs.writeFileSync(f, m[1]);
  try { execFileSync(process.execPath, ["--check", f], { stdio: "pipe" }); pass(`inline script ${i} parses`); }
  catch (e) { fail(`inline script ${i} has a syntax error: ${String(e.stderr || e.message).split("\n").slice(0, 3).join(" ")}`); }
});

// 2. fixes that must not regress
const must = [
  [/hs-stage/, "wall hotspot layer sized to the photo (.hs-stage, v25.1)"],
  [/three\.min\.js"[^>]*integrity="sha512-/, "three.js loaded with an SRI integrity hash (v26.1)"],
  [/decodeURIComponent\(escape\(atob\(/, "UTF-8-safe decoding of pending_photo_updates.json (v26.1)"],
  [/href="privacy-policy\.html"/, "in-app Privacy policy link (Google Play requirement, v26.2)"],
  [/privacy-policy\.html#delete-data/, "in-app Delete my data link (v26.2)"],
];
for (const [re, what] of must) re.test(html) ? pass(what) : fail(`missing: ${what}`);
if (!fs.existsSync(path.join(root, "privacy-policy.html"))) fail("privacy-policy.html is missing from the repo");
else if (!/id="delete-data"/.test(fs.readFileSync(path.join(root, "privacy-policy.html"), "utf8"))) fail("privacy-policy.html lost its #delete-data section (Play Console Data safety links to it)");
else pass("privacy-policy.html has #delete-data");

// 3. no rollback
const ver = (s) => { const m = /<title>[^<]*\(v(\d+(?:\.\d+)*)\)<\/title>/.exec(s); return m ? m[1].split(".").map(Number) : null; };
const cmp = (a, b) => { for (let i = 0; i < Math.max(a.length, b.length); i++) { const d = (a[i] || 0) - (b[i] || 0); if (d) return d; } return 0; };
const v = ver(html);
if (!v) fail("no (vNN.N) version in <title>");
else if (prevPath && fs.existsSync(prevPath)) {
  const pv = ver(fs.readFileSync(prevPath, "utf8"));
  if (pv && cmp(v, pv) < 0) fail(`version v${v.join(".")} is lower than live v${pv.join(".")} - refusing a rollback`);
  else pass(`version v${v.join(".")} (live was v${pv ? pv.join(".") : "?"})`);
} else pass(`version v${v.join(".")}`);

// 4. referenced images exist
const refs = new Set([...html.matchAll(/images\/[A-Za-z0-9_\-./]+\.(?:jpg|jpeg|png|webp)/g)].map((m) => m[0]));
const missing = [...refs].filter((r) => !fs.existsSync(path.join(root, r)));
missing.length ? fail(`${missing.length} referenced images missing, e.g. ${missing.slice(0, 5).join(", ")}`) : pass(`all ${refs.size} referenced images exist`);

// 5. browser checks
async function run(name, viewport, mobile, navSel) {
  const browser = await chromium.launch(process.env.GUARD_CHROME ? { executablePath: process.env.GUARD_CHROME, args: ["--use-gl=swiftshader", "--enable-unsafe-swiftshader"] } : {});
  const ctx = await browser.newContext({ viewport, isMobile: mobile, hasTouch: mobile });
  const page = await ctx.newPage();
  const errors = [];
  page.on("pageerror", (e) => errors.push(e.message));
  await ctx.route("**/*", async (route) => {
    const u = new URL(route.request().url());
    if (u.hostname === "davis.test") {
      const p = u.pathname === "/" ? "/index.html" : decodeURIComponent(u.pathname);
      const local = path.join(root, p);
      if (!local.startsWith(root)) return route.fulfill({ status: 403, body: "" });
      if (fs.existsSync(local) && fs.statSync(local).isFile()) return route.fulfill({ body: fs.readFileSync(local) });
      return route.fulfill({ status: 404, body: "" });
    }
    if (u.hostname === "cdnjs.cloudflare.com") {
      // Real three.js, so the SRI hash is checked. GUARD_THREE_FILE is only for offline local tests.
      if (process.env.GUARD_THREE_FILE) return route.fulfill({ body: fs.readFileSync(process.env.GUARD_THREE_FILE), contentType: "application/javascript", headers: { "Access-Control-Allow-Origin": "*" } });
      return route.continue();
    }
    return route.fulfill({ status: 404, body: "" }); // no GitHub API or other network calls
  });
  try {
    await page.goto("https://davis.test/index.html", { waitUntil: "load", timeout: 60000 });
    await page.waitForTimeout(3000);
    (await page.evaluate(() => typeof THREE !== "undefined" && !!document.querySelector("canvas")))
      ? pass(`${name}: three.js loaded (SRI ok) and 3D canvas rendered`) : fail(`${name}: 3D view did not render (three.js blocked or failed)`);
    for (const v of ["walls", "drawers", "search", "safety"]) {
      const btn = page.locator(`${navSel}[data-view="${v}"]`);
      if (!(await btn.count())) { fail(`${name}: no "${v}" tab button`); continue; }
      await btn.first().click(); await page.waitForTimeout(700);
      const r = await page.evaluate(() => ({
        broken: [...document.images].filter((i) => i.offsetParent && i.complete && i.naturalWidth === 0).length,
        wide: document.documentElement.scrollWidth > innerWidth + 1,
      }));
      if (r.broken) fail(`${name}/${v}: ${r.broken} broken images`);
      if (r.wide) fail(`${name}/${v}: page scrolls sideways`);
    }
    await page.locator(`${navSel}[data-view="walls"]`).first().click(); await page.waitForTimeout(400);
    const walls = page.locator("[data-wl]"); let outside = 0;
    for (let i = 0; i < await walls.count(); i++) {
      const w = walls.nth(i); if (!(await w.isVisible())) continue;
      await w.click(); await page.waitForTimeout(250);
      outside += await page.evaluate(() => {
        const img = document.querySelector(".wide-map-wrap img"); if (!img) return 0;
        const ib = img.getBoundingClientRect();
        return [...document.querySelectorAll(".hs-box")].filter((h) => { const b = h.getBoundingClientRect();
          return b.left < ib.left - 2 || b.right > ib.right + 2 || b.top < ib.top - 2 || b.bottom > ib.bottom + 2; }).length;
      });
    }
    outside ? fail(`${name}: ${outside} wall hotspot boxes spill outside their photo`) : pass(`${name}: all wall hotspot boxes inside their photos`);
    errors.length ? fail(`${name}: JavaScript errors: ${errors.slice(0, 3).join(" | ")}`) : pass(`${name}: no JavaScript errors`);
  } catch (e) { fail(`${name}: page check crashed: ${e.message.split("\n")[0]}`); }
  await browser.close();
}

(async () => {
  await run("desktop", { width: 1440, height: 900 }, false, ".nav-btn");
  await run("phone", { width: 390, height: 844 }, true, ".bnav-btn");
  if (failures.length) { console.log(`\nSafety guard FAILED (${failures.length}). Nothing was committed; the live site is unchanged.`); process.exit(1); }
  console.log("\nSafety guard passed.");
})();

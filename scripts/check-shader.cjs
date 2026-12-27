// Runs the app's own shader, look.frag, in WebGL 2 and compares it with what Finish.look gave in the unit tests.
// First: ./gradlew testDebugUnitTest --tests '*FinishTest'. Then: node scripts/check-shader.cjs. Needs Playwright with Chromium.
const { chromium } = require("playwright"), fs = require("fs"), path = require("path");
const root = path.join(__dirname, ".."), at = (n) => path.join(root, "app/build/shader", n);
const list = JSON.parse(fs.readFileSync(at("list.json"))), b64 = (n) => fs.readFileSync(at(n)).toString("base64");
(async () => {
  const browser = await chromium.launch({ args: ["--use-angle=swiftshader", "--enable-unsafe-swiftshader"] }), page = await browser.newPage();
  const all = await page.evaluate(({ list, shader, input, cubes }) => {
    const bytes = (s) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
    const { w, h, side } = list, g = document.createElement("canvas").getContext("webgl2");
    if (!g) return "no WebGL 2";
    const part = (kind, text) => { const s = g.createShader(kind); g.shaderSource(s, text); g.compileShader(s); if (!g.getShaderParameter(s, g.COMPILE_STATUS)) throw Error(g.getShaderInfoLog(s)); return s; };
    const programs = [0, 1].map((pass) => {
      const p = g.createProgram();
      g.attachShader(p, part(g.VERTEX_SHADER, "#version 300 es\nvoid main() { gl_Position = vec4(gl_VertexID == 1 ? 3. : -1., gl_VertexID == 2 ? 3. : -1., 0., 1.); }"));
      g.attachShader(p, part(g.FRAGMENT_SHADER, shader.replace("\n", `\n#define PASS ${pass}\n`)));
      g.linkProgram(p); if (!g.getProgramParameter(p, g.LINK_STATUS)) throw Error(g.getProgramInfoLog(p));
      return p;
    });
    const texture = (kind, filter) => { const t = g.createTexture(); g.bindTexture(kind, t); for (const k of [g.TEXTURE_MIN_FILTER, g.TEXTURE_MAG_FILTER]) g.texParameteri(kind, k, filter); for (const k of [g.TEXTURE_WRAP_S, g.TEXTURE_WRAP_T, g.TEXTURE_WRAP_R]) g.texParameteri(kind, k, g.CLAMP_TO_EDGE); return t; };
    const frame = (inside, format, type) => { const t = texture(g.TEXTURE_2D, g.NEAREST); g.texImage2D(g.TEXTURE_2D, 0, inside, w, h, 0, format, type, null); const f = g.createFramebuffer(); g.bindFramebuffer(g.FRAMEBUFFER, f); g.framebufferTexture2D(g.FRAMEBUFFER, g.COLOR_ATTACHMENT0, g.TEXTURE_2D, t, 0); return [f, t]; };
    const photo = texture(g.TEXTURE_2D, g.NEAREST); g.texImage2D(g.TEXTURE_2D, 0, g.RGBA, w, h, 0, g.RGBA, g.UNSIGNED_BYTE, bytes(input));
    const frames = [frame(g.RGB10_A2, g.RGBA, g.UNSIGNED_INT_2_10_10_10_REV), frame(g.RGBA8, g.RGBA, g.UNSIGNED_BYTE)];
    g.viewport(0, 0, w, h);
    return list.all.map(([much, sharp, core], n) => {
      g.activeTexture(g.TEXTURE1); texture(g.TEXTURE_3D, g.LINEAR);
      g.texImage3D(g.TEXTURE_3D, 0, g.RGB16F, side, side, side, 0, g.RGB, g.FLOAT, new Float32Array(bytes(cubes[n]).buffer));
      programs.forEach((p, pass) => {
        const u = (name) => g.getUniformLocation(p, name);
        g.bindFramebuffer(g.FRAMEBUFFER, frames[pass][0]); g.useProgram(p);
        g.activeTexture(g.TEXTURE0); g.bindTexture(g.TEXTURE_2D, pass ? frames[0][1] : photo);
        g.uniform1i(u("photo"), 0); g.uniform1i(u("cube"), 1); g.uniform1f(u("side"), side); g.uniform1f(u("much"), much); g.uniform1f(u("sharp"), sharp); g.uniform1f(u("core"), core);
        g.drawArrays(g.TRIANGLES, 0, 3);
      });
      const out = new Uint8Array(w * h * 4); g.readPixels(0, 0, w, h, g.RGBA, g.UNSIGNED_BYTE, out);
      if (g.getError()) throw Error("WebGL error");
      return Array.from(out);
    });
  }, { list, shader: fs.readFileSync(path.join(root, "app/src/main/assets/look.frag"), "utf8"), input: b64("in.rgba"), cubes: list.all.map((_, n) => b64(`${n}.cube`)) });
  await browser.close();
  if (typeof all === "string") throw Error(all);
  let bad = false;
  all.forEach((got, n) => {
    const right = fs.readFileSync(at(`${n}.rgba`)); let most = 0, off = 0;
    got.forEach((v, i) => { const d = Math.abs(v - right[i]); most = Math.max(most, d); if (d > 1) off++; });
    console.log(`case ${n}: ${most} of 255 at most, ${((off / got.length) * 100).toFixed(2)}% differ by more than 1`);
    bad ||= most > 3;
  });
  if (bad) { console.error("The graphics chip and the saved photo would differ."); process.exit(1); }
})();

#!/usr/bin/env node
// Log diagnosis for dev / production runs.
// Rules ported from npm dsh-minecraft-mod-dev@1.5.5 lib/diagnose.mjs (package.json: MIT),
// tuned for MC 1.7.10 + Forge (JDK8, SRG names, no datagen).
// Usage: node tools/diagnose-log.js [logfile|-]   (default: eclipse/logs/latest.log)
// Exit code: 0 = no known pattern, 1 = at least one rule hit, 2 = file unreadable.

const fs = require('fs');
const path = require('path');
const ROOT = path.resolve(__dirname, '..');
const MAX_BYTES = 400000;

function tailText(file) {
  if (file === '-') return fs.readFileSync(0, 'utf8');
  const st = fs.statSync(file);
  if (st.size <= MAX_BYTES) return fs.readFileSync(file, 'utf8');
  const fd = fs.openSync(file, 'r');
  try {
    const buf = Buffer.alloc(MAX_BYTES);
    fs.readSync(fd, buf, 0, MAX_BYTES, st.size - MAX_BYTES);
    return buf.toString('utf8');
  } finally {
    fs.closeSync(fd);
  }
}

const RULES = [
  {
    id: 'mixin-apply',
    category: 'Mixin',
    severity: 'error',
    match: /Mixin apply for mod .* failed|MixinApplyError|InvalidMixinException|MixinTransformerError/i,
    title: 'Mixin 注入失败',
    advice: '目标方法签名/mappings 版本不符，或 refMap 漏补（本树 build.gradle refMapPatches）。核对 @Inject 目标成员的 SRG 描述符。',
  },
  {
    id: 'nosuchmethod',
    category: '映射 / 版本不匹配',
    severity: 'error',
    match: /NoSuchMethodError|NoSuchFieldError|NoSuchMethodException/i,
    title: '调用了不存在的成员（映射/版本不匹配）',
    advice: '1.7.10：dev 与 production SRG 名不匹配（GradleStart 不重映射 production jar -> func_xxx 报错）；或反射字符串用了 MCP 名生产环境找不到（双名兼容）。',
  },
  {
    id: 'classnotfound',
    category: '依赖',
    severity: 'error',
    match: /ClassNotFoundException|NoClassDefFoundError/i,
    title: '类缺失',
    advice: '前置 mod 不在，或软依赖反射漏了 try/catch Throwable；compat 层是否编进 jar。',
  },
  {
    id: 'duplicate-registry',
    category: '注册表',
    severity: 'error',
    match: /Duplicate registration|already registered|Duplicate key|registry entry .* already exists/i,
    title: '重复注册',
    advice: '同一注册名注册两次（GameRegistry.registerBlock 重复/多入口类）。',
  },
  {
    id: 'unsupported-class-version',
    category: 'JDK',
    severity: 'error',
    match: /Unsupported class file major version|has been compiled by a more recent version/i,
    title: 'JDK 版本不匹配',
    advice: '1.7.10 编译与运行都必须 JDK8（源 1.6）。运行在 JDK17+ 会报 class file version 61。',
  },
  {
    id: 'oom',
    category: '内存',
    severity: 'error',
    match: /OutOfMemoryError|Java heap space|GC overhead limit exceeded/i,
    title: '内存不足',
    advice: '调大 org.gradle.jvmargs（如 -Xmx3G）。',
  },
  {
    id: 'missing-dependency-resolution',
    category: '依赖解析',
    severity: 'error',
    match: /Could not resolve|Could not find .*\.jar|Could not GET '|Connect timed out|Read timed out/i,
    title: '依赖下载失败',
    advice: '换 BMCLAPI/阿里云镜像，预热缓存；gradle.properties 可加连接超时参数。',
  },
  {
    id: 'null-pointer',
    category: '空指针',
    severity: 'warn',
    match: /java\.lang\.NullPointerException/i,
    title: '空指针异常',
    advice: '看堆栈里第一个属于 carliber 包的 at 行；常见是客户端/服务端侧对象串侧、注册期未初始化。',
  },
  {
    id: 'missing-texture',
    category: '资源',
    severity: 'warn',
    match: /Unable to load model|Missing texture|FileNotFoundException.*\.(png|json)/i,
    title: '贴图/模型缺失',
    advice: '1.7.10 资源路径对大小写敏感：assets/carliber/... 必须小写且与注册名一致。',
  },
];

function stripColor(s) {
  return String(s).replace(/\u00a7./g, '');
}

function findHits(text) {
  const lines = text.split(/\r?\n/);
  const hits = [];
  for (const rule of RULES) {
    const evidence = [];
    for (let i = 0; i < lines.length && evidence.length < 3; i++) {
      if (rule.match.test(lines[i])) evidence.push({ line: i + 1, text: stripColor(lines[i]).trim().slice(0, 300) });
    }
    if (evidence.length) hits.push({ rule, evidence });
  }
  const compile = [];
  const cp = /^(.*\.(?:java|kt)):(\d+):\s*(error|warning):\s*(.+)$/;
  for (let i = 0; i < lines.length && compile.length < 40; i++) {
    const m = cp.exec(lines[i]);
    if (m) compile.push({ file: m[1], line: Number(m[2]), kind: m[3], msg: m[4] });
  }
  if (compile.length) {
    hits.push({
      rule: {
        id: 'compile-error', category: '编译', severity: 'error',
        title: `javac 编译错误 ${compile.length} 条`, advice: '按 first error 修；1.7.10 源 1.6 无钻石/数字下划线。',
      },
      evidence: compile.slice(0, 5).map(c => ({ line: 0, text: `${c.file}:${c.line}: ${c.kind}: ${c.msg}` })),
    });
  }
  return { hits, lines };
}

function main() {
  const args = process.argv.slice(2);
  const file = args[0] || path.join(ROOT, 'eclipse', 'logs', 'latest.log');
  let text;
  try {
    if (file !== '-' && !fs.existsSync(file)) {
      console.error('[diagnose-log] file not found: ' + file);
      process.exit(2);
    }
    text = tailText(file);
  } catch (e) {
    console.error('[diagnose-log] cannot read ' + file + ': ' + e.message);
    process.exit(2);
  }
  const { hits, lines } = findHits(text);
  if (!hits.length) {
    console.log('[diagnose-log] no known pattern in ' + (file === '-' ? 'stdin' : file)
      + ' (' + lines.length + ' lines)');
    const tail = lines.filter(l => l.trim()).slice(-8);
    if (tail.length) {
      console.log('--- tail ---');
      for (const l of tail) console.log(l.slice(0, 220));
    }
    return;
  }
  for (const { rule, evidence } of hits) {
    console.log(`[${rule.id}] (${rule.category}, ${rule.severity}) ${rule.title}`);
    console.log('  advice: ' + rule.advice);
    for (const ev of evidence) {
      console.log('  ' + (ev.line ? 'L' + ev.line + ': ' : '') + ev.text);
    }
  }
  process.exitCode = 1;
}

main();

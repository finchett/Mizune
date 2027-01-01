// Builds the extension for Chrome and for Firefox from the same sources:
//   node build.mjs           dist/chrome and dist/firefox
//   node build.mjs --watch   the same, again on every change
//   node build.mjs --zip     and a zip of each, for the stores (Chrome's without its key)
//   node build.mjs --dev     and Chrome's copied to ~/.mizune-dev/chrome, which reloads itself
//                            in a browser that has it loaded unpacked whenever it's built again
// The two differ only in their manifests: manifest.json holds what they share, and its
// "chrome" and "firefox" parts are merged into each one's own.
import * as esbuild from 'esbuild';
import { cpSync, existsSync, mkdirSync, readdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { execFileSync } from 'node:child_process';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const watch = process.argv.includes('--watch');
const zip = process.argv.includes('--zip');
const dev = process.argv.includes('--dev');
// a development build's own id: the background reloads the extension when the folder's has changed
const devBuild = dev ? String(Date.now()) : '';
const devFolder = join(homedir(), '.mizune-dev', 'chrome');
// the extension's version follows the app's
const version = readFileSync(join(here, '../gradle.properties'), 'utf8').match(/^appVersion=(.+)$/m)[1].trim();

// The apps' Google Analytics keys, for the anonymous usage counts (usage.ts), from where Gradle
// reads them: ORG_GRADLE_PROJECT_ variables, or ~/.gradle/gradle.properties. Without them nothing's sent.
function gradleProperty(name) {
  const fromEnv = process.env[`ORG_GRADLE_PROJECT_${name}`];
  if (fromEnv) return fromEnv;
  const file = join(process.env.GRADLE_USER_HOME ?? join(homedir(), '.gradle'), 'gradle.properties');
  if (!existsSync(file)) return '';
  return readFileSync(file, 'utf8').match(new RegExp(`^${name}=(.*)$`, 'm'))?.[1].trim() ?? '';
}
const analytics = {
  ANALYTICS_MEASUREMENT_ID: JSON.stringify(gradleProperty('analyticsMeasurementId')),
  ANALYTICS_API_SECRET: JSON.stringify(gradleProperty('analyticsApiSecret')),
};

const entries = {
  background: 'src/background.ts',
  offscreen: 'src/offscreen.ts',
  page: 'src/page/page.ts',
  content: 'src/content/main.ts',
  options: 'src/options.ts',
  note: 'src/note.ts',
  welcome: 'src/welcome.ts',
  card: 'src/card.ts',
};

// Mizune's own code, built for JavaScript (core's js target), which the engine runs
const repo = join(here, '..');
if (!process.env.MIZUNE_SKIP_CORE) {
  execFileSync(join(repo, process.platform === 'win32' ? 'gradlew.bat' : 'gradlew'), ['-q', ':core:jsBrowserProductionLibraryDistribution'], { cwd: repo, stdio: 'inherit' });
}

// Kotlin writes some things in an order that changes from build to build, and here they're put
// in order, so the same sources always build the same files (Firefox's reviewers rebuild and
// compare): a class's interfaces, where none of them has a method of its own and the order
// means nothing; and the standard library's polyfills, which don't depend on one another,
// except that the typed arrays' fill takes Array's, so the plain "if (typeof ...)" ones go first.
function steadyPolyfills(text) {
  return text.replace(/(\/\/region block: polyfills\n)([\s\S]*?\n)(\/\/endregion)/, (all, start, body, end) => {
    const blocks = [];
    let block = '';
    for (const line of body.split('\n').slice(0, -1)) {
      block += line + '\n';
      if (/^\}\)?;?$/.test(line)) {
        blocks.push(block);
        block = '';
      }
    }
    // not laid out as expected: left as it is
    if (block) return all;
    const key = (b) => (b.startsWith('if (typeof ') ? '0' : '1') + b;
    return start + blocks.sort((a, b) => (key(a) < key(b) ? -1 : key(a) > key(b) ? 1 : 0)).join('') + end;
  });
}

const steadyKotlin = {
  name: 'steady-kotlin',
  setup(build) {
    build.onLoad({ filter: /core[\\/]build[\\/]dist[\\/]js[\\/].*\.mjs$/ }, (args) => {
      const text = readFileSync(args.path, 'utf8');
      const contents = steadyPolyfills(text.replace(/^(initMetadataFor\w+\(.*\[)([\w$]+(?:, [\w$]+)+)(\].*)$/gm, (line, before, list, after) => {
        const names = list.split(', ');
        return names.some((n) => text.includes(`protoOf(${n}).`)) ? line : before + names.sort().join(', ') + after;
      }));
      return { contents, loader: 'js' };
    });
  },
};

function manifest(target) {
  const base = JSON.parse(readFileSync(join(here, 'manifest.json'), 'utf8'));
  const own = base[target];
  delete base.chrome;
  delete base.firefox;
  const merged = { ...base, ...own, version };
  // (Firefox's button starts out on the toolbar; Chrome's is pinned by hand)
  merged.action = { ...base.action, ...(own.action ?? {}) };
  merged.permissions = [...(base.permissions ?? []), ...(own.permissions ?? [])];
  merged.host_permissions = [...(base.host_permissions ?? []), ...(own.host_permissions ?? [])];
  // a site one browser has from the start isn't also one it asks for later
  merged.optional_host_permissions = (base.optional_host_permissions ?? []).filter((o) => !merged.host_permissions.includes(o));
  if (!merged.optional_host_permissions.length) delete merged.optional_host_permissions;
  // a development build looks for a newer one every half minute too, while nothing else wakes it
  if (dev && target === 'chrome') merged.permissions.push('alarms');
  return merged;
}

async function build(target) {
  const out = join(here, 'dist', target);
  rmSync(out, { recursive: true, force: true });
  mkdirSync(out, { recursive: true });
  cpSync(join(here, 'public'), out, { recursive: true });
  // Localisation stays in the package once instead of being embedded in every script.
  const localisations = readdirSync(join(here, 'src')).filter(file => /^[a-z]{2}\.json$/.test(file)).sort();
  if (target === 'firefox') rmSync(join(out, 'offscreen.html'));
  writeFileSync(join(out, 'manifest.json'), JSON.stringify(manifest(target), null, 2));
  cpSync(join(here, 'node_modules/kuromoji/dict'), join(out, 'ipadic'), { recursive: true });
  for (const file of ['kuromoji/LICENSE-2.0.txt', 'kuromoji/NOTICE.md', 'doublearray/LICENSE.txt']) {
    cpSync(join(here, 'node_modules', file), join(out, 'ipadic', file));
  }
  // SQLite finds its WebAssembly beside the engine's script
  cpSync(join(here, 'node_modules/@sqlite.org/sqlite-wasm/dist/sqlite3.wasm'), join(out, 'sqlite3.wasm'));
  const common = {
    outdir: out,
    bundle: true,
    target: target === 'chrome' ? 'chrome116' : 'firefox128',
    sourcemap: watch ? 'inline' : false,
    logLevel: 'warning',
    // core's build imports fflate, which is installed here
    nodePaths: [join(here, 'node_modules')],
    define: { ...analytics, DEV_BUILD: JSON.stringify(target === 'chrome' ? devBuild : '') },
    plugins: [steadyKotlin],
    // the toolbar button's icon, drawn in the page's dialogs, which can't load the extension's files
    loader: { '.png': 'dataurl' },
  };
  const builds = [
    {
      ...common,
      entryPoints: Object.fromEntries(Object.entries(entries).filter(([name]) => target === 'chrome' || name !== 'offscreen')
        .map(([name, file]) => [name, join(here, file)])),
      format: 'iife',
    },
    {
      outdir: join(out, 'localisation'),
      entryPoints: localisations.map(file => join(here, 'src', file)),
      loader: { '.json': 'copy' },
    },
    // the engine's worker is a module, for SQLite's import.meta.url
    { ...common, entryPoints: { engine: join(here, 'src/engine.ts'), 'anki-worker': join(here, 'src/anki-worker.ts') }, format: 'esm' },
  ];
  for (const options of builds) {
    if (watch) {
      const context = await esbuild.context(options);
      await context.watch();
    } else {
      await esbuild.build(options);
    }
  }
  if (zip) {
    const file = join(here, 'dist', `mizune-${version}-${target}.zip`);
    rmSync(file, { force: true });
    execFileSync('zip', ['-qr', file, '.'], { cwd: out });
    // The key only keeps an unpacked build's id the same as the store's; the Chrome Web Store
    // refuses a new item whose manifest has one, and knows its own id, so the zip goes without.
    if (manifest(target).key) {
      const bare = join(here, 'dist', `.${target}-store`);
      rmSync(bare, { recursive: true, force: true });
      mkdirSync(bare);
      const { key, ...rest } = manifest(target);
      writeFileSync(join(bare, 'manifest.json'), JSON.stringify(rest, null, 2));
      execFileSync('zip', ['-qj', file, join(bare, 'manifest.json')]);
      rmSync(bare, { recursive: true });
    }
    console.log(`dist/mizune-${version}-${target}.zip`);
  }
}

await build('chrome');
await build('firefox');
if (dev) {
  writeFileSync(join(here, 'dist/chrome/build-id.txt'), devBuild);
  // copied beside it, then swapped in whole, so the browser never reloads half a build
  const next = `${devFolder}.next`;
  rmSync(next, { recursive: true, force: true });
  mkdirSync(dirname(devFolder), { recursive: true });
  cpSync(join(here, 'dist/chrome'), next, { recursive: true });
  rmSync(devFolder, { recursive: true, force: true });
  renameSync(next, devFolder);
  console.log(`development build in ${devFolder}`);
}
if (watch) console.log('watching for changes');

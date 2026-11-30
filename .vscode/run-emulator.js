'use strict';

const fs = require('fs');
const path = require('path');
const { execFileSync, spawn } = require('child_process');

const PKG = 'com.stradaos.launcher.debug';
const ACTIVITY = `${PKG}/com.stradaos.launcher.Main`;

const args = process.argv.slice(2);
const avdIdx = args.indexOf('--avd');
const avdName = avdIdx >= 0 && args[avdIdx + 1] ? args[avdIdx + 1] : 'Automotive_1408p_landscape_with_Google_Play';

const sdkRoot = process.env.ANDROID_HOME
  || process.env.ANDROID_SDK_ROOT
  || path.join(process.env.LOCALAPPDATA || '', 'Android', 'Sdk');

const adb = path.join(sdkRoot, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const emulatorBin = path.join(sdkRoot, 'emulator', process.platform === 'win32' ? 'emulator.exe' : 'emulator');

if (!fs.existsSync(adb)) {
  console.error(`No se encontró adb en: ${adb}`);
  process.exit(1);
}

function runAdb(adbArgs, opts = {}) {
  return execFileSync(adb, adbArgs, { encoding: 'utf8', stdio: opts.stdio || 'pipe' });
}

function findRunningEmulator() {
  const out = runAdb(['devices', '-l']);
  const lines = out.split(/\r?\n/).slice(1).map((l) => l.trim()).filter(Boolean);
  const emus = lines.filter((l) => l.startsWith('emulator-') && /\sdevice(\s|$)/.test(l));
  if (emus.length === 0) return null;
  const car = emus.find((l) => /car|automotive/i.test(l));
  return (car || emus[0]).split(/\s+/)[0];
}

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

async function ensureEmulator() {
  let serial = findRunningEmulator();
  if (serial) {
    console.log(`Usando emulador activo: ${serial}`);
    return serial;
  }
  if (!fs.existsSync(emulatorBin)) {
    console.error(`No hay emulador corriendo y no se encontró ${emulatorBin}`);
    process.exit(1);
  }
  console.log(`Iniciando emulador ${avdName}...`);
  const child = spawn(emulatorBin, ['-avd', avdName], {
    detached: true,
    stdio: 'ignore'
  });
  child.unref();

  const deadline = Date.now() + 180000;
  while (Date.now() < deadline) {
    serial = findRunningEmulator();
    if (serial) {
      try {
        const booted = runAdb(['-s', serial, 'shell', 'getprop', 'sys.boot_completed']).trim();
        if (booted === '1') {
          console.log(`Emulador listo: ${serial}`);
          return serial;
        }
      } catch (_) {
        // aún arrancando
      }
    }
    await sleep(2000);
  }
  console.error('Tiempo agotado esperando al emulador.');
  process.exit(1);
}

function findDebugApk() {
  const dir = path.join(process.cwd(), 'app', 'build', 'outputs', 'apk', 'debug');
  if (!fs.existsSync(dir)) return null;
  const apks = fs.readdirSync(dir)
    .filter((f) => f.toLowerCase().endsWith('.apk'))
    .map((f) => ({ full: path.join(dir, f), mtime: fs.statSync(path.join(dir, f)).mtimeMs }))
    .sort((a, b) => b.mtime - a.mtime);
  return apks.length > 0 ? apks[0].full : null;
}

async function main() {
  const apk = findDebugApk();
  if (!apk) {
    console.error('No se encontró el APK debug en app/build/outputs/apk/debug.');
    process.exit(1);
  }
  const serial = await ensureEmulator();

  console.log(`Instalando ${path.basename(apk)} en ${serial}...`);
  runAdb(['-s', serial, 'install', '-r', apk], { stdio: 'inherit' });

  console.log(`Abriendo ${ACTIVITY}...`);
  runAdb(['-s', serial, 'shell', 'am', 'start', '-n', ACTIVITY], { stdio: 'inherit' });

  await sleep(1000);
  let pid = '';
  try {
    pid = runAdb(['-s', serial, 'shell', 'pidof', PKG]).trim().split(/\s+/)[0] || '';
  } catch (_) {
    pid = '';
  }

  console.log(pid
    ? `StradaOS corriendo (PID ${pid}). Mostrando logcat (detén la depuración para cerrar)...`
    : 'StradaOS lanzado. Mostrando logcat (detén la depuración para cerrar)...');

  const logArgs = pid
    ? ['-s', serial, 'logcat', '-v', 'time', `--pid=${pid}`]
    : ['-s', serial, 'logcat', '-v', 'time', 'AndroidRuntime:E', '*:S'];
  const log = spawn(adb, logArgs, { stdio: 'inherit' });

  const stop = () => {
    try { log.kill(); } catch (_) { }
    process.exit(0);
  };
  process.on('SIGINT', stop);
  process.on('SIGTERM', stop);
  log.on('exit', (code) => process.exit(code || 0));
}

main().catch((err) => {
  console.error(err && err.message ? err.message : err);
  process.exit(1);
});

const test = require('node:test');
const assert = require('node:assert/strict');
const { app, expectVisible, fill, launchApp, selector, tap } = require('../src/android');

function fakeDevice(serial = 'emulator-5554', avdName = 'runform-qa-disposable-smoke') {
  const calls = [];
  return {
    calls,
    serial: () => serial,
    shell: async command => {
      calls.push(['shell', command]);
      if (command === 'getprop ro.kernel.qemu') return Buffer.from('1\n');
      if (command === 'getprop ro.boot.qemu.avd_name') return Buffer.from(avdName + '\n');
      return Buffer.from('');
    },
    wait: async (...args) => { calls.push(['wait', ...args]); },
    fill: async (...args) => { calls.push(['fill', ...args]); },
    tap: async (...args) => { calls.push(['tap', ...args]); }
  };
}

async function withResetEnv(values, run) {
  const keys = ['QA_CLEAR_APP_DATA', 'QA_DISPOSABLE_AVD_NAME', 'ANDROID_SERIAL'];
  const prior = Object.fromEntries(keys.map(key => [key, process.env[key]]));
  try {
    for (const key of keys) {
      if (values[key] === undefined) delete process.env[key];
      else process.env[key] = values[key];
    }
    await run();
  } finally {
    for (const key of keys) {
      if (prior[key] === undefined) delete process.env[key];
      else process.env[key] = prior[key];
    }
  }
}

test('default launch never clears app data', async () => {
  await withResetEnv({}, async () => {
    const device = fakeDevice('physical-phone');
    await launchApp(device);
    assert.equal(device.calls.some(([, command]) => command.startsWith('pm clear ')), false);
    assert.equal(device.calls.some(([, command]) => command.startsWith('am force-stop ')), true);
  });
});

test('native helpers use installed AndroidDevice selector API', async () => {
  const device = fakeDevice();
  await expectVisible(device, 'login_email');
  await fill(device, 'login_email', 'runner@example.test');
  await tap(device, 'login_submit');
  assert.deepEqual(device.calls, [
    ['wait', selector('login_email')],
    ['wait', selector('login_email')],
    ['fill', selector('login_email'), 'runner@example.test'],
    ['wait', selector('login_submit')],
    ['tap', selector('login_submit')]
  ]);
});

test('reset rejects physical device before any shell mutation', async () => {
  await withResetEnv({
    QA_CLEAR_APP_DATA: '1',
    ANDROID_SERIAL: 'physical-phone',
    QA_DISPOSABLE_AVD_NAME: 'runform-qa-disposable-smoke'
  }, async () => {
    const device = fakeDevice('physical-phone');
    await assert.rejects(launchApp(device), /App-data clearing requires/);
    assert.deepEqual(device.calls, []);
  });
});

test('malformed package identity cannot reach device shell', async () => {
  const originalPackage = app.packageName;
  const device = fakeDevice();
  try {
    app.packageName = 'com.example;pm clear com.other';
    await assert.rejects(launchApp(device), /valid Android package name/);
    assert.deepEqual(device.calls, []);
  } finally {
    app.packageName = originalPackage;
  }
});

test('reset rejects emulator name mismatch before app mutation', async () => {
  await withResetEnv({
    QA_CLEAR_APP_DATA: '1',
    ANDROID_SERIAL: 'emulator-5554',
    QA_DISPOSABLE_AVD_NAME: 'runform-qa-disposable-smoke'
  }, async () => {
    const device = fakeDevice('emulator-5554', 'personal-avd');
    await assert.rejects(launchApp(device), /not the named disposable AVD/);
    assert.equal(device.calls.some(([, command]) => command.startsWith('pm clear ')), false);
  });
});

test('reset is allowed only on explicitly named verified disposable emulator', async () => {
  await withResetEnv({
    QA_CLEAR_APP_DATA: '1',
    ANDROID_SERIAL: 'emulator-5554',
    QA_DISPOSABLE_AVD_NAME: 'runform-qa-disposable-smoke'
  }, async () => {
    const device = fakeDevice();
    await launchApp(device);
    assert.equal(
      device.calls.filter(([, command]) => command === `pm clear ${app.packageName}`).length,
      1
    );
  });
});

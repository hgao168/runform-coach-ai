const { _android } = require('@playwright/test');

function env(name, fallback) {
  return process.env[name] || fallback;
}

const app = {
  packageName: env('APP_PACKAGE', 'com.runformcoach.runformcoachai'),
  activity: process.env.APP_ACTIVITY,
  tags: {
    email: env('TAG_LOGIN_EMAIL', 'login_email'),
    password: env('TAG_LOGIN_PASSWORD', 'login_password'),
    submit: env('TAG_LOGIN_SUBMIT', 'login_submit'),
    error: env('TAG_LOGIN_ERROR', 'login_error'),
    home: env('TAG_HOME_SCREEN', 'home_screen'),
    profileTab: env('TAG_PROFILE_TAB', 'profile_tab'),
    profileList: env('TAG_PROFILE_LIST', 'profile_list'),
    logout: env('TAG_LOGOUT', 'profile_logout'),
    logoutConfirm: env('TAG_LOGOUT_CONFIRM', 'profile_logout_confirm'),
    register: env('TAG_REGISTER_LINK', 'register_link'),
    forgotPassword: env('TAG_FORGOT_PASSWORD_LINK', 'forgot_password_link')
  }
};

function selector(tag) {
  // Compose exposes testTag as an Android resource id only when the app enables
  // testTagsAsResourceId on the relevant semantics subtree.
  return { res: tag };
}

async function connectAndroid() {
  const devices = await _android.devices();
  const serial = process.env.ANDROID_SERIAL;
  const candidates = serial
    ? devices.filter(device => device.serial() === serial)
    : devices;

  if (candidates.length !== 1) {
    await Promise.all(devices.map(device => device.close()));
    throw new Error(
      `Expected exactly one Android device${serial ? ` with serial ${serial}` : ''}; ` +
      `found ${candidates.length}. Set ANDROID_SERIAL when multiple devices are online.`
    );
  }

  for (const device of devices) {
    if (device !== candidates[0]) await device.close();
  }
  return candidates[0];
}

function validateAppIdentity() {
  if (!/^[A-Za-z_][\w]*(?:\.[A-Za-z_][\w]*)+$/.test(app.packageName)) {
    throw new Error('APP_PACKAGE must be a valid Android package name.');
  }
  if (app.activity && !/^\.?[A-Za-z_][\w.$]*$/.test(app.activity)) {
    throw new Error('APP_ACTIVITY must be a valid Android activity class.');
  }
}

async function verifyDisposableAvd(device) {
  const serial = device.serial();
  const expectedName = process.env.QA_DISPOSABLE_AVD_NAME || '';
  if (process.env.QA_CLEAR_APP_DATA !== '1' ||
      process.env.ANDROID_SERIAL !== serial ||
      !/^emulator-\d+$/.test(serial) ||
      !/^runform-qa-disposable-[a-z0-9_-]+$/.test(expectedName)) {
    throw new Error('App-data clearing requires QA_CLEAR_APP_DATA=1, explicit emulator ANDROID_SERIAL, and a runform-qa-disposable-* AVD name.');
  }
  const qemu = (await device.shell('getprop ro.kernel.qemu')).toString().trim();
  const actualName = (await device.shell('getprop ro.boot.qemu.avd_name')).toString().trim();
  if (qemu !== '1' || actualName !== expectedName) {
    throw new Error('Refusing app-data clearing: device is not the named disposable AVD.');
  }
}

async function launchApp(device, { clearData = process.env.QA_CLEAR_APP_DATA === '1' } = {}) {
  validateAppIdentity();
  if (clearData) await verifyDisposableAvd(device);
  await device.shell(`am force-stop ${app.packageName}`);
  if (clearData) await device.shell(`pm clear ${app.packageName}`);

  if (app.activity) {
    await device.shell(`am start -W -n ${app.packageName}/${app.activity}`);
  } else {
    await device.shell(
      `monkey -p ${app.packageName} -c android.intent.category.LAUNCHER 1`
    );
  }
}

async function waitFor(device, tag) {
  await device.wait(selector(tag));
}

async function fill(device, tag, value) {
  await waitFor(device, tag);
  await device.fill(selector(tag), value);
}

async function tap(device, tag) {
  await waitFor(device, tag);
  await device.tap(selector(tag));
}

async function expectVisible(device, tag) {
  await waitFor(device, tag);
}

module.exports = {
  app,
  connectAndroid,
  expectVisible,
  fill,
  launchApp,
  selector,
  tap,
  waitFor
};

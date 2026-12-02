#!/system/bin/sh
# Runs ON the phone (adb shell), started by scripts/setup-phone.sh. Safe to run again.
# Every change is listed in docs/installing.md ("What setup changes"); scripts/phone/restore.sh undoes them.
PKG=uk.me.jamez.doovdroid
GUARD=$PKG/$PKG.GuardService
LISTENER=$PKG/$PKG.BadgeListener
T9=com.marshaltec.ime.t9ime/.T9IME
RINGTONE=content://$PKG.ringtone/british_ring.ogg  # RingtoneProvider in the launcher
OLD_RING=/sdcard/Ringtones/Doovdroid-British-ring.ogg
# Play Store stays ENABLED (the guard hides it): WhatsApp needs it for updates. See docs/troubleshooting.md.
DISABLE="com.facebook.katana com.google.android.youtube com.android.chrome com.google.android.gm"

step() { echo "== $*"; }

step "permissions for the launcher"
for p in CALL_PHONE READ_CONTACTS READ_CALL_LOG READ_SMS; do pm grant $PKG android.permission.$p; done

step "WhatsApp badge: notification access"
cmd notification allow_listener $LISTENER

step "guard: accessibility service, added beside the ones already on"
cur=$(settings get secure enabled_accessibility_services)
case "$cur" in
  *"$GUARD"*) echo "already on" ;;
  null|"") settings put secure enabled_accessibility_services "$GUARD" ;;
  *) settings put secure enabled_accessibility_services "$cur:$GUARD" ;;
esac
settings put secure accessibility_enabled 1

step "keyboard: T9 on the keypad"
ime enable $T9 >/dev/null
ime set $T9

step "red key (= power key) hangs up calls"
settings put secure incall_power_button_behavior 2

step "lift to wake off: in calls it also blanks the screen when the phone is held up, and then red can't hang up"
settings put secure wake_gesture_enabled 0
am stopservice -n com.android.settings/.display.MyService >/dev/null 2>&1 || true

step "keypad backlight on (Settings' button light; it lights in the evening slot, 18:00-06:00)"
settings put secure button_light_enabled 1

step "ringtone: a classic British ring-ring, from inside the launcher (scripts/make-ringtone.py)"
# Not a file on /sdcard: Android plays ringtones from system_server, which can't read shared storage.
# A personal ringtone already chosen from the launcher (scripts/make-clip.sh) is kept.
case "$(settings get system ringtone)" in
  content://$PKG.ringtone/*) echo "keeping the launcher ringtone already chosen" ;;
  *) settings put system ringtone "$RINGTONE" ;;
esac
now=$(settings get system ringtone)
echo "ringtone is now: $now"
case "$now" in content://$PKG.ringtone/*) ;; *) echo "!! Android didn't accept it (see logcat SettingsProvider); ringtone left as it was" ;; esac
# An earlier setup copied it to /sdcard/Ringtones instead; tidy that away (after the switch above,
# so the ringtone never points at a deleted file).
if [ "$now" != "${now#content://$PKG.ringtone/}" ] && [ -f "$OLD_RING" ]; then
  rm -f "$OLD_RING"
  am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$OLD_RING" >/dev/null
fi

step "switch off apps nobody uses"
for p in $DISABLE; do pm disable-user --user 0 $p; done

step "phone app: Doovdroid's simple call screen"
cmd role add-role-holder android.app.role.DIALER $PKG
echo "phone app is now: $(cmd role get-role-holders android.app.role.DIALER)"

step "home screen"
cmd role add-role-holder android.app.role.HOME $PKG
echo "home is now: $(cmd role get-role-holders android.app.role.HOME)"

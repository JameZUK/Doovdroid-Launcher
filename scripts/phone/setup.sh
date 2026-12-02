#!/system/bin/sh
# Runs ON the phone (adb shell), started by scripts/setup-phone.sh. Safe to run again.
# Every change is listed in docs/installing.md ("What setup changes"); scripts/phone/restore.sh undoes them.
PKG=uk.me.jamez.doovdroid
GUARD=$PKG/$PKG.GuardService
LISTENER=$PKG/$PKG.BadgeListener
T9=com.marshaltec.ime.t9ime/.T9IME
RING=/sdcard/Ringtones/Doovdroid-British-ring.ogg  # pushed by setup-phone.sh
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

step "ringtone: a classic British ring-ring"
if [ -f "$RING" ]; then
  am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$RING" >/dev/null
  id=""
  for i in 1 2 3 4 5 6; do
    id=$(content query --uri content://media/external/audio/media --projection _id:_data | grep "/${RING##*/}\$" | sed 's/.*_id=\([0-9]*\),.*/\1/' | head -1)
    [ -n "$id" ] && break
    sleep 1
  done
  if [ -n "$id" ]; then
    settings put system ringtone "content://media/external/audio/media/$id"
    echo "ringtone is now: $(settings get system ringtone)"
  else
    echo "the media scanner hasn't found $RING yet; ringtone left as it was (run setup again)"
  fi
else
  echo "no $RING (setup-phone.sh pushes it); ringtone left as it was"
fi

step "switch off apps nobody uses"
for p in $DISABLE; do pm disable-user --user 0 $p; done

step "phone app: Doovdroid's simple call screen"
cmd role add-role-holder android.app.role.DIALER $PKG
echo "phone app is now: $(cmd role get-role-holders android.app.role.DIALER)"

step "home screen"
cmd role add-role-holder android.app.role.HOME $PKG
echo "home is now: $(cmd role get-role-holders android.app.role.HOME)"

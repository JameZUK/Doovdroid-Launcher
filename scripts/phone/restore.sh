#!/system/bin/sh
# Runs ON the phone: undoes scripts/phone/setup.sh, back to how the phone was found on 2026-11-11.
# Leaves the launcher installed; `adb uninstall uk.me.jamez.doovdroid` removes it too.
PKG=uk.me.jamez.doovdroid
GUARD=$PKG/$PKG.GuardService
LISTENER=$PKG/$PKG.BadgeListener
GBOARD=com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
RING=/sdcard/Ringtones/Doovdroid-British-ring.ogg
DISABLE="com.facebook.katana com.google.android.youtube com.android.chrome com.google.android.gm"

step() { echo "== $*"; }

step "home screen back to the Doov launcher"
cmd role add-role-holder android.app.role.HOME com.dp.op
echo "home is now: $(cmd role get-role-holders android.app.role.HOME)"

step "phone app back to Android's dialler"
cmd role add-role-holder android.app.role.DIALER com.android.dialer
echo "phone app is now: $(cmd role get-role-holders android.app.role.DIALER)"

step "apps back on"
for p in $DISABLE; do pm enable --user 0 $p; done

step "red key in calls: back to the default (screen off)"
settings delete secure incall_power_button_behavior

step "lift to wake back on"
settings put secure wake_gesture_enabled 1
am startservice -n com.android.settings/.display.MyService >/dev/null 2>&1 || true

step "keypad backlight setting back off"
settings put secure button_light_enabled 0

step "ringtone back to the phone's own default"
def=$(getprop ro.config.ringtone)
id=$(content query --uri content://media/internal/audio/media --projection _id:_data | grep "/$def\$" | sed 's/.*_id=\([0-9]*\),.*/\1/' | head -1)
[ -n "$id" ] && settings put system ringtone "content://media/internal/audio/media/$id"
echo "ringtone is now: $(settings get system ringtone)"
# Left on /sdcard by an older setup.
if [ -f "$RING" ]; then
  rm -f "$RING"
  am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$RING" >/dev/null
fi

step "keyboard back to Gboard"
ime set $GBOARD

step "guard off (the other accessibility services stay)"
cur=$(settings get secure enabled_accessibility_services)
new=$(echo "$cur" | sed -e "s#:$GUARD##" -e "s#$GUARD:##" -e "s#^$GUARD\$##")
if [ -z "$new" ]; then settings delete secure enabled_accessibility_services; else settings put secure enabled_accessibility_services "$new"; fi

step "WhatsApp badge access off"
cmd notification disallow_listener $LISTENER

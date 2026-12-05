# Ekadasi app export vs GCal (regression data)

Used by `src/test/java/org/gaurabda/EkadasiAppKyivTest.java`.

* `Kyiv/kyiv-<year>-<lang>.tsv` — events the old Ekādaśī app (`ekadasi-android-ii`, 7.KE, main,
  release build signed with the debug key, id `org.holidates.ekadasi.regress`) wrote into the device
  calendar via "GCal export" (place "Київ, Україна", year), read with
  `adb shell content query --uri content://com.android.calendar/events`. Emulator API 37, 05.12.2026.
  Columns: dtstart, dtend (ms UTC), allDay, eventTimezone, title, description (`\n` escaped).
* `all_events_ids.txt`, `event_names_<lang>.txt`, `main_events_gcal_id.txt`, `event_icons.txt` —
  snapshot of ekadasi-suppart resources (festival id → shown name, favourites, icons).
* `strings_<lang>.properties` — app strings: fastingFor, parana title/description, `Ekadasi`
  (jyotisa-assets) and the app's Ekadasi names (`ekadasi.<GCal name>`, ekadasi-assets-ai via
  `IEkadasiUtils.getStringId`).

Generator: `ai-github-projects/ekadasi-donation/scratchpad/old_regress_data.py`.

The test recomputes every month with `gcal-11j.dll` (same query as `GCalKyivTest`), applies the app's
export rules (`GCalExport.exportEvent`) and compares title, description, times, all-day flag. All-day
events are compared by date (the calendar provider keeps them at UTC midnight). App quirks it finds
are written to `target/ekadasi-app/*-observations.txt` without failing the test.

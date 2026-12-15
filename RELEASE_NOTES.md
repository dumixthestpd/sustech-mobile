# SUSTech Mobile v0.3.32

## Upgrading from v0.3.30

This release includes the Home redesign from the withdrawn v0.3.31 release and the fixes that followed. Users of either version can install the APK in place. Android 8.0 or later is required.

## Home and Blackboard

- Drag to reorder cards and shortcuts, hide items, highlight the first card and choose a startup screen. Dark mode is available.
- The timetable focuses on the current part of the day and shows the next class during gaps. Ended classes and exams no longer appear as upcoming.
- Swipe between assignments, see the time remaining and exact deadline, and open the task directly. Submitted work is hidden by default. You can include it to see published grades and feedback.
- Choose multiple reminders per deadline, including 24, 6, 2 and 1 hour before it arrives, or add custom times. Sync reschedules changed deadlines and cancels reminders for confirmed submissions. Reminders require opt-in and notification permission.

## Academics, library and exchange

- Teaching evaluation is now part of Courses & grades. Fill unanswered ratings, edit individual answers and save a draft. The app reads the draft back to verify it. Submit the final evaluation on TIS. Community course reviews remain separate.
- Find discussion rooms under Library and filter by floor, name and future availability. Missing calendar data is marked unknown. Book searches now open the correct holdings tab.
- Combine all eight official exchange filters, including department, exchange period and application status. Personal eligibility is separate. Empty results no longer trigger a sign-in error.
- More compact booking filters and clearer scrolling cues improve readability on small screens and with larger fonts.

## Campus services and Android integration

- Switch shuttle directions, select a stop or use location to find nearby stops. Improved contrast on highlighted cards and removed backgrounds that obscured timetable labels.
- Campus card QR codes stay in portrait. Add shortcuts for the campus card, timetable, shuttle and Blackboard deadlines. Information and shortcut widgets support multiple sizes and independent settings. Pinning depends on launcher support.
- Account settings are grouped by category. An update icon appears when a newer stable release includes an APK.

## Sign-in and experimental features

- Fixed a login loop after rejected credentials. The app distinguishes password errors, verification challenges and rate limits. Android autofill is supported.
- Experimental features are off by default. Emergency help offers step-by-step guidance, campus location selection and dialer links. Web sign-in is available under Account & sign-in and may also be offered after a failed login.
- Starting web sign-in clears existing in-app browser sessions. Accepting the new session removes saved credentials and disables previous account reminders. Only verified service sessions are retained. Sign in again when they expire.
- [CAS human verification #9](https://github.com/dumixthestpd/sustech-mobile/issues/9) still needs testing on affected devices. Services requiring a saved password may be unavailable with web sign-in.

Thanks to @yusancky for contributions to QR orientation, sign-in and CI (#6, #7 and #8).

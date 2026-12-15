# SUSTech Mobile guide

This guide covers the development branch. Some features may be absent from the [latest release](https://github.com/dumixthestpd/sustech-mobile/releases/latest).

## Installation

Grab the APK from [Releases](https://github.com/dumixthestpd/sustech-mobile/releases/latest) (Android 8.0+), open it, allow "install unknown apps"
once, sign in with your school account.

The APK is a sideload build — not a Play Store app. Release v0.3.23 and later install over your
existing copy, so you will not have to uninstall anything to update.

## Sign-in

Password sign-in stores CAS credentials on the device for automatic renewal.

Enable experimental features under Account, then open **Web sign-in** in Account & sign-in.
After a failed password sign-in the app offers the same option directly. If CAS asks
you to wait, retry after the restriction ends. Both sign-in screens support Android
autofill. Tap a field and choose the saved entry for the university site from your
password manager. Complete human verification yourself.
Starting a trial signs out existing pages in the in-app browser. Enter credentials only
on the university CAS page. The trial uses fresh native service sessions and checks
Blackboard, TIS, campus card and exchange separately. Cancel at the result screen to
keep your native account. Choosing **Use this session** removes saved credentials and
disables account reminders. Only verified service sessions are kept on the device.
Return to Account → Account & sign-in → Sign in again on the web when they expire.
Password-dependent services such as printing and evaluation submission may be unavailable.

[Issue #9](https://github.com/dumixthestpd/sustech-mobile/issues/9) remains open pending
real-device CAPTCHA validation. A normal login or a simulated challenge alone cannot
demonstrate that the university accepts verification in WebView. Share only the device,
app version and which services passed. Never share passwords, cookies or callback URLs.

**Forget account** on the Account tab clears credentials and sessions.

Printing needs the campus network (or a VPN back to campus) — PMS answers 403 from outside. You can
check your account state in the Account tab.

## Teaching evaluation

Open **Services → Courses & grades → Teaching evaluation**.
Choose a pending task or saved draft. Drag each slider to rate an item. **Quick rating** fills unanswered ratings on the current page
by default. Choose **Entire questionnaire** only when one score fairly reflects the course,
instructors and teaching assistants. To change existing scores,
check **Replace existing ratings**. Workload choices
and written comments stay yours to fill. Every answer can be changed individually, and Previous /
Next navigate the actual questionnaire pages. Unsaved local edits are private to this account and
device; newer answers from TIS take precedence when edits conflict.

**Save draft** saves all questionnaire pages anonymously, then reads them back. This does not
formally submit an evaluation. If a save cannot be confirmed, edits remain available and another
save requires reloading first. Use **Submit anonymously** on the last page to submit all answers directly.
Check the course and teacher in the confirmation dialog. Submission is final.
If confirmation fails, refresh the task list before taking any further action.

**Open TIS** uses the in-app browser and reuses your current school session.
Pinch to zoom on the desktop questionnaire. If the school asks for verification,
complete it in the browser.
Completed, closed, delegated or unsupported forms open on the official page instead.

## Share course materials and print files

In Blackboard, open a course's materials and tap **Share** beside an attachment, or share it from
its preview. Choose a receiving app in Android's share sheet. It receives the actual file, with
its name and type, rather than a Blackboard link that would require your account. BB downloads and
previews stay in memory; the receiving app may keep its own copy.

For printing, choose **Upload to PMS** in the share sheet. This also works when sharing a file
from another phone app. SUSTech Mobile opens the print-upload screen with that file selected; choose
the print settings and tap **Upload to print queue** when ready. Sharing alone does not upload it.
The upload screen uses a private temporary copy, limited to 200 MB, and PMS still requires campus
network access. The receiver currently accepts one PDF, Word, Excel, JPEG, PNG or plain-text file
at a time; other attachment types can still be shared to compatible apps.

BB materials and incoming print sharing are included in v0.3.30 and later.

## Arrange the home screen

Open **Account → Home layout**. Drag the right-hand handle to reorder cards or service shortcuts;
switch an item on or off to control whether it appears. The first visible card receives green
emphasis when enabled. Changes save automatically. Home previews a three-hour period around now;
an empty period shows the next class instead of a long empty grid. The complete day/week browser
remains in Courses. Pending assignments emphasize remaining time and show the exact due date.
**Show submitted assignments** controls Home and BB Deadlines;
submitted work shows published grades and feedback without a deadline countdown.

**Account → Assignment reminders** offers simultaneous
24/6/2/1-hour reminders and custom lead times. Enable reminders and allow notifications to use them;
changes made elsewhere in BB are reflected after the next successful sync.

## Account settings

Account shows a school-account summary and category rows. **Appearance & language** contains the
system/light/dark theme and language choices. **Home layout** contains card/service drag ordering,
visibility, first-card emphasis, submitted-assignment display and the startup page. **Assignment
reminders** opens the existing multi-time reminder editor. **Permissions** owns location and
notification access; opening a category does not request access or enable reminders.

**Account & sign-in** contains saved-account/session/network details and Remove account. **About &
updates** contains the installed version and release history, with an update card when applicable.
Session probes run in the account detail page, rather than every time the settings directory opens.

## Desktop widgets and shortcuts

Open **Account → Widgets & shortcuts**. For widgets, long-press an empty area of the Android home
screen, open its widget list and search for **SUSTech Mobile** (or 南科大 in Chinese). Choose a size
and drag it into place. Use the widget's settings control or **Configure added widgets** in the app
to change content. Information cards and service shortcuts have separate configuration pages.
Information cards offer compact 2×1, standard 2×2 and wide 4×2 choices. Service shortcuts offer
a single-action 1×1, four-action 2×2 and horizontal 4×1 choice. Actual cell geometry depends on the
launcher. Existing widget configurations and occupied cells are retained; resize an old widget or add
one of the new sizes to use less space. BB widgets use the raw deadline feed, which
can include submitted work; Home and reminders use confirmed pending assignments separately.

Long-press the app icon for **Campus card**, **BB deadlines**, **Campus shuttle** and **Timetable**;
drag an entry onto the home screen. The app also offers system pin requests as a secondary route.
These depend on launcher support: a pending request is not proof that an icon/widget was placed.
Campus card opens the native QR page directly; first-use sign-in retains the requested destination.

## Emergency help

Enable **Account → Experimental features** first (off by default). Emergency help then becomes
available from the top-bar shield, the first Services card, the sign-in screen,
and configurable shortcut widgets, without a saved account or campus connection. Entering starts
foreground location immediately; only Android's required permission dialog is shown. Calls and
instructions never wait for GPS. If permissions, the location switch or a current fix are unavailable,
offline building selection and optional floor/entrance buttons remain usable. Dial actions open the system dialer; they never place a call
automatically. Sharing opens Android's chooser and does not send anything until the user chooses.

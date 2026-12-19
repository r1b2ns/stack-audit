## 1.1.5

- Uses StackAudit 1.1.5: the viewer asks for a GitHub star every 5th time it opens and every 2nd flag change or log share, until you tap Already starred, and Settings has a Support StackAudit section with Star on GitHub and Share StackAudit.

## 1.1.4

- Uses StackAudit 1.1.4: on Android, the Storage tab lists the current values of SharedPreferences files wrapped with `audited`, and Edit Value writes through them keeping the stored type.

## 1.1.3

- Uses StackAudit 1.1.3: tapping a text field inside a scrolling screen of the viewer, such as Edit Value in the Storage tab or a flag override, no longer closes the keyboard right after it opens.
- On iOS, the Storage tab has a Current Values view that lists every UserDefaults key stored right now, including the ones written by `shared_preferences`, with their type, secrets masked and an Edit action on each key.

## 1.1.1

- Uses StackAudit 1.1.1: on iOS, UserDefaults values (including the ones written by `shared_preferences`) can be edited from the Storage tab, and the app reads the edited value from then on.
- The Flags tab lists the flags overridden in the Audit in their own section at the top.

## 1.1.0

- Uses StackAudit 1.1.0: the Monitor tab has a share button that builds a JSON report with the summary, threads, app folders, battery, frame timings, resource events and every sample of the selected window.

## 1.0.0

- Uses StackAudit 1.0.0: the viewer has a Monitor tab with the app's CPU, memory, threads, disk, battery and thermal state. Memory pressure, thermal changes and how the previous run ended are kept in the log.
- Frame timings from `SchedulerBinding.addTimingsCallback` are sent to the Monitor tab. Turn them off with `captureFrames: false`, or change the budget with `frameBudget`.

## 0.1.2

- Uses StackAudit 0.4.3: on iOS, recorded URLSession requests keep the app's cookies and store the cookies they receive.

## 0.1.1

- Uses StackAudit 0.4.2: secrets inside JSON stored in string values are now masked.

## 0.1.0

- First release on pub.dev, in beta.
- `StackAudit.start` with secret masking, access modes, retention and size limits.
- `StackAuditHttpClient` records requests made through `package:http`.
- `StackAuditDioInterceptor` records Dio requests.
- Analytics events, feature flags with local overrides and key-value storage changes.
- On iOS, URLSession traffic from native code and plugins is recorded too.
- Example app with one screen per kind of capture.

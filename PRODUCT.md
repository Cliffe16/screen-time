# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users
One person: the owner, using it on their own Android phone (Samsung, Android 14+) to cut down their own app use. No accounts, no other audiences.

## Product Purpose
Block distracting apps on demand (focus session), on a timetable (schedules), or by a daily open budget (intentions). Success: the owner can see at a glance what is blocked right now and change it in a couple of taps.

## Positioning
A small, private, offline blocker: no account, no streaks or rewards, no paywall.

## Operating Context
Used in short bursts: starting a session before work or bed, adjusting limits, and meeting the block screen mid-scroll. The block screen interrupts another app and must read instantly.

## Capabilities and Constraints
- Focus session with a duration; block-list or allow-list mode.
- Schedules (time window + weekdays, overnight allowed), sharing the session's app selection.
- Per-app daily opens with an "Open anyway" pass of 5 minutes.
- Always exempt: this app, home screens, Settings, default phone app.
- Needs Usage access and Display over other apps; notifications for the ongoing service.
- Detection by UsageStats polling once a second from a foreground service.

## Brand Commitments
Name: Screen Time. Screen layout and flow follow the owner's reference app (BePresent): home built around a large start-session control, an app picker, schedules, and a full-screen block page. Its branding, artwork and copy are not reused.

## Evidence on Hand
None. No testimonials, stats or claims to show.

## Product Principles
- Current state first: what is blocked now, and until when.
- One primary action per screen.
- The block screen never traps: leaving is always one tap.
- Nothing leaves the phone.

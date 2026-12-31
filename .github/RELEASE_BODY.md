## What's new in 6.0.3

ReFra 6.0.3 is a bug-fix release that stops a viewer crash when the viewer hides its controls and the system bars.

### Bug Fixes

- **Viewer crash** — The viewer no longer crashes with "Cannot start a new insets animation" when the status and navigation bars are hidden again before the previous hide has started, for example when a playing video hides its controls, or when the viewer closes during that hide

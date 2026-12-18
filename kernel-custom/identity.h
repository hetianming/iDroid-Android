// SPDX-License-Identifier: GPL-3.0-or-later

// Which device the firmware in the root is for: what sysctl and the framebuffer report.
// fwprep writes it beside the IOKit registry (/System/Library/Caches/idroid/identity, lines
// of key=value) from the device tree and the root's SystemVersion.plist; a root without
// the file is the phone's (iPhone14,7 on iOS 27.2.1), as every root was before there was one.
#pragma once
#include <cstdint>

namespace idroid::identity {

struct Identity {
  char machine[32] = "iPhone14,7";      // hw.machine, hw.product
  char board[32] = "D27AP";             // hw.model, hw.target
  char target_type[32] = "D27";         // hw.targettype
  char hostname[32] = "iPhone";
  char os_build[32] = "24B156";         // kern.osversion
  char os_version[32] = "27.2.1";       // kern.osproductversion
  char kern_version[192] =
      "Darwin Kernel Version 27.2.0: Tue Oct 13 21:26:30 PDT 2026; root:xnu-13432.42.3~28/RELEASE_ARM64_T8110";
  uint32_t panel_width = 1170, panel_height = 2532, panel_ppi = 460;
  // [custom] simulated model: hw.cpufamily is derived from the model (see bsd_sysctl.cpp).
  uint32_t cpufamily = 0xda33d83du;     // A15 by default, like the stock iPhone14,7.
};

// Optional phone display for this boot. The dimensions are backing pixels.
bool configure_display(const char* spec);
unsigned display_scale();

// [custom] Override the reported device model (--device-model). Must be called before get().
// Sets machine/board/target_type/cpufamily consistently from a known iPhone identifier.
// Returns false for an unrecognized identifier.
bool set_device_model(const char* model);
// Whether a --device-model override was set (so callers only relabel when simulating).
bool model_overridden();

// Read once a process, from the root set at start.
const Identity& get();
// Whether the root is a phone's (the firmware iDroid was made for), a watch's, or a Mac's.
bool phone();
bool watch();
bool mac();
// Whether the root's system is iOS, a phone's or an iPad's (iPadOS): what the two have in
// common and a watch's has not (launchd's personas).
bool ios();

}  // namespace idroid::identity

// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain;

interface IBrainShellService {
    String exec(String command);
    boolean isAlive();
    void destroy() = 16777114;
}

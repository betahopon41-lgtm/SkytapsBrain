// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified for Skytaps Brain on 2026-12-22. See NOTICE.md.

package io.github.himanshujain112.skytaps.brain;

interface IBrainShellService {
    void destroy() = 16777114;
    String exec(String command) = 1;
    boolean isAlive() = 2;
}

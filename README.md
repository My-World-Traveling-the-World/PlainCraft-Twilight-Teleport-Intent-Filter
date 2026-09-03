# PlainCraft TwilightTeleport Intent Filter

- Keeps cinematics for intentional high-level teleports such as `/tp`, Xaero map commands, Waystones, and portal transitions.
- Prevents low-level server position corrections from starting the cinematic.
- While HyperSpeed CPU protection is active, suppresses unknown same-dimension teleport cinematics while leaving the underlying teleport untouched.
- Starts the native departure cinematic and destination `7x7` prewarm at the same time. The real deferred teleport is released only when all 49 chunks are FULL and light-correct.
- Uses a monotonic wall-clock deadline of ten seconds. If the strict `49/49` requirement is not met, the native session is cleared at the source while the destination ticket continues prewarming in the background for a later retry.
- If all 49 chunks are already loaded and light-correct, the original teleport path runs immediately without another ticket or regeneration.
- Preserves TwilightTeleport's native `RENDER_READY` checks for loaded chunk ratio, terrain sections, Sodium mesh work, and GPU uploads; the center chunk no longer forces an early successful result.
- While the real destination radius `6` streams in, pauses new VSS requests and temporarily suspends Voxy service workers. It requires the client `3x3`, at least 49 real chunk objects, and two seconds with no active or waiting Sodium mesh jobs; an eight-second safety timeout remains.
- On release, cancels stale VSS requests from the previous location, restarts its spiral scan at the destination, and revalidates cached `not generated` entries only within radius 12.
- Voxy resumes at two workers while nearby VSS columns arrive, then returns to the captured normal worker count after eight ready columns or a four-second recovery timeout.
- Caps destination prewarming at four concurrent tickets. A timed-out attempt retains its ticket until completion or a three-minute background limit.
- Polls the cached 49-chunk FULL+light state at most once per real second; TwilightTeleport's per-tick retry path only reads O(1) cached state and the monotonic deadline.
- Exposes server-only `TeleportDestinationPrewarmer.active()` for AutoTune/Chunky QoS reflection without loading any client class.
- Disconnect, death, server stop, and a later replacement teleport remove their stale pending ticket/session state; retained arrival tickets expire after ten seconds.
- Low-level corrections remain immediate and never create destination prewarm work.

The patch is intentionally limited to TwilightTeleport `0.1.1` on Minecraft `1.21.1`.

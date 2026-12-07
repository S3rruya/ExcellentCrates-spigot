package su.nightexpress.excellentcrates.opening;

/** A concurrent opening claimed the last eligible reward, or this spinner has no eligible reward. */
public final class NoAvailableRewardException extends IllegalStateException {
    public NoAvailableRewardException() {
        super("No eligible crate rewards remain.");
    }
}

package su.nightexpress.excellentcrates.data;

import java.util.concurrent.atomic.AtomicLong;

/** Written by region threads and acknowledged by the single storage writer after a commit. */
public abstract class StoredRow {
    private final AtomicLong revision = new AtomicLong();
    private volatile long storedRevision;
    private volatile boolean newRow;

    public final void markNew() {
        this.newRow = true;
        this.changed(true);
    }

    public final boolean needsInsert() { return this.newRow; }
    public final long revision() { return this.revision.get(); }
    public final boolean needsWrite() { return this.newRow || this.revision() != this.storedRevision; }

    protected final void changed(boolean dirty) {
        if (dirty) this.revision.incrementAndGet();
        else this.storedRevision = this.revision();
    }

    final void committed(long version) {
        this.storedRevision = version;
        this.newRow = false;
    }
}

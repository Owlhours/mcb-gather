package mcb.gather.job;

import java.io.IOException;

/** The file was written by a newer version of the mod: this one may read it, not write it. */
public final class NewerVersionException extends IOException {
    private static final long serialVersionUID = 1;

    NewerVersionException(String message) { super(message); }
}

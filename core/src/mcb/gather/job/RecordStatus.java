package mcb.gather.job;

/** What reading a record file gave. NEWER: a newer mod wrote it; readable as far as this one knows it, not to be written. */
public enum RecordStatus { MISSING, OK, NEWER, DAMAGED }

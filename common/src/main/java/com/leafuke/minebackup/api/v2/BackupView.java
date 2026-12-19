package com.leafuke.minebackup.api.v2;

import java.util.List;
import java.util.Optional;

/** Read-only source history, optionally projected onto one branch. */
public record BackupView(Scope scope, Optional<Branch> active, Optional<Branch> viewed,
                         boolean divergent, String revision, List<Entry> entries, Optional<OperationFailure> failure) {
    public enum Scope { FLAT, ALL_BRANCHES, BRANCH }
    public record Branch(BranchRef reference, String name) {}
    public record Entry(BackupReference reference, BackupDetail detail, boolean local, boolean ready,
                        boolean cloudRestorable) {
        public Entry(BackupReference reference, BackupDetail detail, boolean local, boolean ready) {
            this(reference, detail, local, ready, false);
        }
    }
    public BackupView { entries = List.copyOf(entries); }
    public static BackupView failed(OperationFailure failure) {
        return new BackupView(Scope.FLAT, Optional.empty(), Optional.empty(), false, "", List.of(), Optional.of(failure));
    }
}

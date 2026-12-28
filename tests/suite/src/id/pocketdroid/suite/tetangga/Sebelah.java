package id.pocketdroid.suite.tetangga;

import id.pocketdroid.suite.Tabel;

/** In another package than what it extends: it does not override what only that package sees. */
public class Sebelah extends Tabel.Dasar {
    public int own() { return 2; }
    protected int shared() { return 20; }
}

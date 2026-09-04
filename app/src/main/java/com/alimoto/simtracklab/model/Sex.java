package com.alimoto.simtracklab.model;

/** Biological sex is used only as a coefficient selector in the published
 *  physiology regressions (Keytel 2005, Gulati 2010, Uth 2004). */
public enum Sex {
    MALE("Pria"),
    FEMALE("Wanita");

    public final String label;

    Sex(String label) { this.label = label; }
}

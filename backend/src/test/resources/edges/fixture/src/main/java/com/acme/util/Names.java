package com.acme.util;

public final class Names {

    private Names() {}

    public static String normalize(String name) {
        return name.strip();
    }
}

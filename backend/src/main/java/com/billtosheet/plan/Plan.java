package com.billtosheet.plan;

public enum Plan {
    FREE, PRO;

    public String id() {
        return name().toLowerCase();
    }
}

package com.example.bpp.platform;

/** Kinds of asynchronous job. The names are the contract's {@code Job.type} values. */
public enum JobType {
    LOAD,
    OPTIMIZE_DEPLOYMENT,
    MONTH_END_CLOSE
}

package com.oncall.tools;

/** READ never changes anything; WRITE changes a running system and needs approval; CONTROL ends the run. */
public enum Risk { READ, WRITE, CONTROL }

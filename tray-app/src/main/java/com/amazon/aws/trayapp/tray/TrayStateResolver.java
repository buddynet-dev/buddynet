package com.amazon.aws.trayapp.tray;

interface TrayStateResolver {
    TrayState state();
    float progress();
    String statusText();
}

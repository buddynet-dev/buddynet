package com.amazon.aws.tray_app.tray;

interface TrayStateResolver {
    TrayState state();
    float progress();
    String statusText();
}

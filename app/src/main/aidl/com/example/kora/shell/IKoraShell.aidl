package com.example.kora.shell;

import android.view.InputEvent;

interface IKoraShell {
    String exec(String cmd);
    boolean injectInputEvent(in InputEvent event, int targetUid);
    void destroy();
}

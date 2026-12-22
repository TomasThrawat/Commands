package com.hyouka.commands;

import android.os.Bundle;

interface ICommandService {
    // Shizuku calls this transaction code to stop the UserService process.
    void destroy() = 16777114;
    Bundle execute(String command, long commandId) = 1;
    boolean cancel(long commandId) = 2;
}

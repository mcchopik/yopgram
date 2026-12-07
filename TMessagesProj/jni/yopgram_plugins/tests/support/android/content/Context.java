// SPDX-License-Identifier: GPL-2.0-or-later
// Portable compilation only; Android UI behavior is not simulated by these tests.
package android.content;
public abstract class Context {
    public abstract Context getApplicationContext();
    public abstract java.io.File getNoBackupFilesDir();
}

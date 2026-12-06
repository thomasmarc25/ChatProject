package com.chatsystem.admin.ui;

import com.chatsystem.admin.data.AdminRepository;

import javax.swing.SwingWorker;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

final class AdminTask {
    private AdminTask() {}

    static void mutate(AdminRepository repository, Runnable action, Runnable success, Consumer<String> failure) {
        if (!repository.isLive()) {
            action.run();
            success.run();
            return;
        }
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                action.run();
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    repository.refresh();
                    success.run();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    failure.accept("Thao tác bị gián đoạn.");
                } catch (ExecutionException ex) {
                    failure.accept(ex.getCause().getMessage());
                }
            }
        }.execute();
    }
}

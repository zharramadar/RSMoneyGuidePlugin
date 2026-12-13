package com.rsmoneyguide;

import java.io.IOException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Owned by the EDT. Wake only for the refresh button or the next automatic check. */
final class WikiFeed
{
    private static final Logger LOG = LoggerFactory.getLogger(WikiFeed.class);
    private static final long MINUTE = 60_000L;
    private final WikiClient client;
    private final Executor worker;
    private final Consumer<List<WikiMethod>> receive;
    private final Runnable updateStatus;
    private final LongSupplier clock;
    private final Timer timer = new Timer(0, event -> tick());
    private WikiClient.Refresh pending;
    private long manualAt;
    private long automaticAt;
    private String lastSuccess;
    private int failures;
    private boolean visible;
    private boolean enabled;
    private boolean closed;

    WikiFeed(WikiClient client, Executor worker, Consumer<List<WikiMethod>> receive, Runnable updateStatus)
    {
        this(client, worker, receive, updateStatus, System::currentTimeMillis);
    }

    WikiFeed(WikiClient client, Executor worker, Consumer<List<WikiMethod>> receive,
             Runnable updateStatus, LongSupplier clock)
    {
        this.client = client;
        this.worker = worker;
        this.receive = receive;
        this.updateStatus = updateStatus;
        this.clock = clock;
        timer.setRepeats(false);
    }

    void setEnabled(boolean value)
    {
        if (closed || enabled == value)
        {
            return;
        }
        enabled = value;
        if (!enabled)
        {
            timer.stop();
            if (pending != null)
            {
                pending.cancel();
                pending = null;
            }
            lastSuccess = null;
            failures = 0;
            automaticAt = manualAt;
        }
        tick();
    }

    void activate()
    {
        visible = true;
        tick();
    }

    void deactivate()
    {
        visible = false;
        timer.stop();
    }

    void close()
    {
        deactivate();
        setEnabled(false);
        closed = true;
        client.close();
    }

    private void tick()
    {
        if (available() && clock.getAsLong() >= automaticAt)
        {
            refresh();
            return;
        }
        schedule();
    }

    private void schedule()
    {
        timer.stop();
        if (visible && enabled && pending == null)
        {
            long now = clock.getAsLong();
            long manual = Math.max(manualAt, client.retryAt());
            long next = now < manual ? manual : automaticAt;
            timer.setInitialDelay((int) Math.min(Integer.MAX_VALUE, Math.max(1, next - now)));
            timer.start();
        }
        updateStatus.run();
    }

    boolean available()
    {
        return visible && enabled && pending == null && clock.getAsLong() >= Math.max(manualAt, client.retryAt());
    }

    String status()
    {
        if (!enabled)
        {
            return "Wiki off";
        }
        if (pending != null)
        {
            return "Updating wiki…";
        }
        if (failed())
        {
            return lastSuccess == null ? "Wiki unavailable" : "Stale · " + lastSuccess;
        }
        return lastSuccess == null ? "OSRS Wiki" : "Wiki · " + lastSuccess;
    }

    boolean failed()
    {
        return failures != 0;
    }

    void refresh()
    {
        if (!available())
        {
            schedule();
            return;
        }
        timer.stop();
        manualAt = clock.getAsLong() + MINUTE;
        WikiClient.Refresh request = client.new Refresh();
        pending = request;
        worker.execute(() ->
        {
            try
            {
                List<WikiMethod> methods = request.load();
                SwingUtilities.invokeLater(() -> complete(request, methods));
            }
            catch (IOException | RuntimeException e)
            {
                LOG.debug("Couldn't refresh OSRS money making guide", e);
                SwingUtilities.invokeLater(() -> complete(request, null));
            }
        });
        updateStatus.run();
    }

    private void complete(WikiClient.Refresh request, List<WikiMethod> methods)
    {
        if (request != pending)
        {
            return;
        }
        pending = null;
        if (methods == null)
        {
            failures = Math.min(failures + 1, 5);
            automaticAt = clock.getAsLong() + Math.min(15, 1 << failures) * MINUTE;
        }
        else
        {
            failures = 0;
            automaticAt = clock.getAsLong() + 15 * MINUTE;
            lastSuccess = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
            receive.accept(methods);
        }
        schedule();
    }
}

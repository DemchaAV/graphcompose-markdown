package io.github.demchaav.markdown.benchmark;

import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Broken;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Failed;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.NotReached;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Reads;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Result;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compares what the checks found with the known failures. Only exactly the listed failures are
 * accepted. A new or different failure is a problem, and so is a listing whose failure is gone.
 */
public final class BenchmarkVerdict {

    private BenchmarkVerdict() {
    }

    public static List<String> problems(List<BenchmarkCheck> checks, List<KnownFailure> known) {
        List<String> problems = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (BenchmarkCheck check : checks) {
            if (!ids.add(check.id())) {
                problems.add("two checks have the id " + check.id());
            }
        }
        Map<String, KnownFailure> listed = new HashMap<>();
        for (KnownFailure failure : known) {
            KnownFailure other = listed.putIfAbsent(failure.check(), failure);
            if (other != null) {
                problems.add(other.file() + " and " + failure.file() + " list the same check " + failure.check());
            }
            if (!ids.contains(failure.check())) {
                problems.add(failure.file() + " lists an unknown check " + failure.check());
            }
        }
        Set<NotReached> explained = explained(checks, listed);
        for (BenchmarkCheck check : checks) {
            judge(check, listed.get(check.id()), explained, problems);
        }
        return problems;
    }

    private static void judge(BenchmarkCheck check, KnownFailure listing, Set<NotReached> explained,
                              List<String> problems) {
        if (check.results().isEmpty()) {
            problems.add(check.id() + " looked at nothing");
        }
        boolean reached = false;
        boolean failedAsListed = false;
        for (Result result : check.results()) {
            String where = check.id() + " [" + result.target() + "]";
            if (result instanceof Broken broken) {
                problems.add(where + " broke: " + broken.cause());
            } else if (result instanceof NotReached notReached) {
                if (!explained.contains(notReached)) {
                    problems.add(where + " was not reached, and no known failure explains it: "
                            + notReached.renderFailure());
                }
            } else {
                reached = true;
                if (result instanceof Failed failed) {
                    if (listing == null) {
                        problems.add(where + " is a new failure: " + failed.observation());
                    } else if (listing.observed().equals(failed.observation())) {
                        failedAsListed = true;
                    } else {
                        problems.add(where + " differs from " + listing.file() + ": " + failed.observation());
                    }
                }
            }
        }
        if (listing != null && !reached) {
            problems.add(listing.file() + " lists " + check.id() + ", which was reached nowhere");
        } else if (listing != null && !failedAsListed) {
            problems.add(listing.file() + " is out of date: " + check.id() + " no longer fails as listed");
        }
    }

    /**
     * The missing outputs that a known failure explains. A render check must have failed on the
     * same target with exactly the listed exception. Any other exception explains nothing.
     */
    private static Set<NotReached> explained(List<BenchmarkCheck> checks, Map<String, KnownFailure> listed) {
        Set<NotReached> out = new HashSet<>();
        for (BenchmarkCheck check : checks) {
            KnownFailure listing = listed.get(check.id());
            if (check.reads() == Reads.RENDER && listing != null) {
                for (Result result : check.results()) {
                    if (result instanceof Failed failed && failed.observation().equals(listing.observed())) {
                        out.add(new NotReached(failed.target(), failed.observation()));
                    }
                }
            }
        }
        return out;
    }
}

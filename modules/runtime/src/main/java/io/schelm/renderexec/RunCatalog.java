// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import io.schelm.binding.BindingIndex;
import io.schelm.renderexec.RenderExecutionException.EntryOrigin;
import io.schelm.renderexec.RenderExecutionException.PreparationOrigin;
import io.schelm.renderexec.RenderExecutionException.ValueOrigin;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** Owner-thread state for one traversal of the prepared plan. */
final class RunCatalog {
    private static final int CYCLE_FRAMES = 8;

    private enum State { UNRESOLVED, CONSTRUCTING, READY, FAILED }

    private static final class Slot {
        final RunKey<?> key;
        final ValueOrigin registration;
        State state;
        RunFactory<?> factory;
        Object value;

        Slot(RunKey<?> key, ValueOrigin registration, State state) {
            this.key = key;
            this.registration = registration;
            this.state = state;
        }
    }

    record Provider(RunKey<?> key, ValueOrigin origin) {}

    private final Thread owner = Thread.currentThread();
    private final BindingIndex<Provider> providers = new BindingIndex<>(BindingIndex.Scope.RENDER);
    private final BindingIndex<Slot> slots = new BindingIndex<>(BindingIndex.Scope.RENDER);
    private final Deque<Slot> constructing = new ArrayDeque<>();
    private final ExecutionFailure failure;

    RunCatalog(PreparedValues prepared, ExecutionFailure failure) {
        this.failure = failure;
        if (prepared != null) {
            for (var value : prepared.values()) {
                var origin = new PreparationOrigin(prepared.packageId(), prepared.preparer(), value.relationship());
                declare(value.key(), origin);
                var slot = new Slot(value.key(), origin, State.READY);
                slot.value = value.value();
                slots.putIfAbsent(value.key(), slot);
            }
        }
    }

    Provider declare(RunKey<?> key, ValueOrigin origin) {
        return providers.putIfAbsent(key, new Provider(key, origin));
    }

    Provider provider(RunKey<?> key) { return providers.get(key); }

    List<BindingIndex.Candidate<Provider>> sameNameProviders(RunKey<?> key) { return providers.named(key.name()); }

    static String wrongContract(List<? extends BindingIndex.Candidate<?>> candidates) {
        var contracts = candidates.stream().limit(4).map(candidate -> candidate.address().contract().getName()).toList();
        String detail = "Provider's declared class " + contracts.getFirst() + " has a different Class identity";
        return candidates.size() == 1 ? detail : detail + "; available contracts " + contracts;
    }

    boolean onOwnerThread() { return Thread.currentThread() == owner; }

    RunValues open(EntryOrigin origin) {
        failure.active(origin);
        return new RunValues(origin, failure, this);
    }

    void verifyProvided(RunValues active, List<RunKey<?>> promised) {
        failure.verifySuccess();
        for (var key : promised) {
            if (slots.get(key) == null)
                throw active.reject("provides", key, null, active.origin(), "Promised value was not registered", null);
        }
    }

    void value(RunValues active, RunKey<?> key, Object value) {
        var slot = register(active, "value", key, State.READY);
        slot.value = checkedValue(active, "value", slot, value);
    }

    void factory(RunValues active, String operation, RunKey<?> key, RunFactory<?> factory, boolean eager) {
        var slot = register(active, operation, key, State.UNRESOLVED);
        if (factory == null) throw reject(active, operation, slot, "Factory is null");
        slot.factory = factory;
        if (eager) construct(active, operation, slot);
    }

    <T> T require(RunValues active, RunKey<T> key) {
        var slot = lookup(active, "require", key);
        return key.type().cast(switch (slot.state) {
            case READY -> slot.value;
            case UNRESOLVED -> construct(active, "require", slot);
            case CONSTRUCTING -> throw reject(active, "require", slot, cycle(slot));
            case FAILED -> throw new IllegalStateException("Failed construction without a recorded failure");
        });
    }

    private Slot register(RunValues active, String operation, RunKey<?> key, State state) {
        validateKey(active, operation, key);
        var provider = providers.get(key);
        if (provider != null) {
            if (!provider.origin().equals(active.origin()))
                throw active.reject(operation, key, null, provider.origin(), "Only the declaring provider may register this key", null);
        }
        var slot = new Slot(key, active.origin(), state);
        var previous = slots.putIfAbsent(key, slot);
        if (previous != null)
            throw active.reject(operation, key, previous.registration, providerOrigin(key),
                "Duplicate registration; already declared as " + previous.key.type().getName(), null);
        return slot;
    }

    private Slot lookup(RunValues active, String operation, RunKey<?> key) {
        validateKey(active, operation, key);
        var slot = slots.get(key);
        if (slot == null) {
            ValueOrigin provider = providerOrigin(key);
            var alternatives = provider == null ? slots.named(key.name()) : List.<BindingIndex.Candidate<Slot>>of();
            if (!alternatives.isEmpty())
                throw active.reject(operation, key, alternatives.getFirst().value().registration,
                        null, wrongContract(alternatives), null);
            throw active.reject(operation, key, null, provider, "Value is unregistered", null);
        }
        return slot;
    }

    private void validateKey(RunValues active, String operation, RunKey<?> key) {
        failure.verifySuccess();
        String problem = RunKey.problem(key);
        if (problem != null) throw active.reject(operation, key, null, null, problem, null);
    }

    private ValueOrigin providerOrigin(RunKey<?> key) {
        var provider = providers.get(key);
        return provider == null ? null : provider.origin();
    }

    private Object checkedValue(RunValues active, String operation, Slot slot, Object value) {
        if (!slot.key.type().isInstance(value))
            throw reject(active, operation, slot, "Expected nonnull " + slot.key.type().getName()
                + ", received " + (value == null ? "null" : value.getClass().getName()));
        return value;
    }

    private Object construct(RunValues active, String operation, Slot slot) {
        var factory = slot.factory;
        slot.factory = null;
        slot.state = State.CONSTRUCTING;
        constructing.addLast(slot);
        try {
            Object value = factory.create(active);
            failure.verifySuccess();
            slot.value = checkedValue(active, operation, slot, value);
            slot.state = State.READY;
            return slot.value;
        } catch (VirtualMachineError | ThreadDeath fatal) {
            throw fatal;
        } catch (Throwable cause) {
            failure.verifySuccess();
            throw active.reject(operation, slot.key, slot.registration, providerOrigin(slot.key), "Factory failed", cause);
        } finally {
            constructing.removeLast();
            if (slot.state == State.CONSTRUCTING) slot.state = State.FAILED;
        }
    }

    private String cycle(Slot repeated) {
        var chain = new StringBuilder("Recursive shared construction: ").append(frame(repeated));
        int count = 0;
        for (var frames = constructing.descendingIterator(); frames.hasNext();) {
            var slot = frames.next();
            if (slot == repeated) break;
            if (count++ == CYCLE_FRAMES) {
                chain.append(" <- ...");
                break;
            }
            chain.append(" <- ").append(frame(slot));
        }
        return chain.append(" <- ").append(frame(repeated)).toString();
    }

    private static String frame(Slot slot) {
        return slot.key.name() + " at " + slot.registration;
    }

    private RenderExecutionException reject(RunValues active, String operation, Slot slot, String reason) {
        return active.reject(operation, slot.key, slot.registration, providerOrigin(slot.key), reason, null);
    }
}

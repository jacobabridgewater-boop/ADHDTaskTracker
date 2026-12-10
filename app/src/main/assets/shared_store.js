/**
 * @file shared_store.js
 * @description Centralized State Management for the ADHD Task Tracker SPA.
 *
 * This module implements a robust persistence layer using `localStorage`, serving as the
 * "Single Source of Truth" for the entire application. It manages tasks, scoring,
 * energy modes, and system settings.
 *
 * Key Features:
 * - Reactive state updates via CustomEvents.
 * - Automated weekly score resets based on ISO week numbers.
 * - Data normalization and sanitization to prevent state corruption.
 * - XML-based data portability (Import/Export).
 *
 * --- DETAILED ARCHITECTURE COMMENTARY ---
 * This store module acts as the offline transactional database context for the application.
 * All views subscribe to mutative changes by listening for the 'adhd-task-store-change' custom event hook.
 * This guarantees a clean, predictable data flow loop where layout components remain decoupled from
 * write operations.
 */

// Global state unique pointer key used to create an isolated partition in localStorage.
const ADHD_STORAGE_KEY = "adhd-task-tracker-shared-v1";

/**
 * The TaskStore module provides methods to interact with and modify the application state.
 * It follows a unidirectional data flow pattern: UI -> Store -> LocalStorage -> UI Event.
 *
 * @namespace TaskStore
 */
const TaskStore = (() => {
    // Local alias cache referencing our root key constant string value.
    const STORAGE_KEY = ADHD_STORAGE_KEY;

    // In-memory state cache to prevent high-frequency synchronous I/O and JSON parsing
    let cachedState = null;

    /** @enum {string} Valid status options bound directly to dashboard energy filters */
    const VALID_MODES = [
        "burnout",
        "normal",
        "hyperfocus"
    ];

    /**
     * Generates a unique, URL-safe identifier for new tasks.
     * Evaluates active timestamps combined with random base-36 alphabetic slices.
     * @returns {string} A unique ID string.
     */
    function makeId() {
        return (
            Date.now().toString(36) +
            "-" +
            Math.random().toString(36).slice(2, 8)
        );
    }

    /**
     * Ensures a value is a valid finite number.
     * Casts elements safely, falling back to 0 to prevent downstream evaluation crashes.
     * @param {*} value - The value to convert.
     * @returns {number} The parsed number or 0 if invalid.
     */
    function toNumber(value) {
        const parsed = Number(value);
        return Number.isFinite(parsed) ? parsed : 0;
    }

    /**
     * Calculates the ISO week number for a given date.
     * Serves as the central operational engine enforcing automated reset loops.
     * @param {Date} d - The date to check.
     * @returns {number} The ISO week number.
     */
    function getWeekNumber(d) {
        d = new Date(Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()));
        d.setUTCDate(d.getUTCDate() + 4 - (d.getUTCDay() || 7));
        var yearStart = new Date(Date.UTC(d.getUTCFullYear(), 0, 1));
        var weekNo = Math.ceil((((d - yearStart) / 86400000) + 1) / 7);
        return d.getUTCFullYear() * 100 + weekNo;
    }

    /**
     * Sanitizes and validates a task object against the internal schema.
     * Enforces the Capstone priority formula multiplier layout settings: (10 * importance) + (15 * urgency).
     * @param {Object} rawTask - The raw data to normalize.
     * @returns {Object} A sanitized task object.
     */
    function normalizeTask(rawTask) {
        const task = rawTask && typeof rawTask === "object" ? rawTask : {};

        const importance = toNumber(task.importance);
        const urgency = toNumber(task.urgency);

        return {
            id: String(task.id || makeId()),
            name: String(task.name || ""),
            place: String(task.place || ""),
            date: String(task.date || ""),
            time: String(task.time || ""),
            importance: String(importance),
            urgency: String(urgency),
            pinned: Boolean(task.pinned),
            score: task.score != null
                ? toNumber(task.score)
                : (10 * importance) + (15 * urgency)
        };
    }

    /**
     * Validates the entire application state object, filling in defaults for missing fields.
     * Hardens object graphs on application boot up cycles against memory corruption.
     * @param {Object} rawState - The state to normalize.
     * @returns {Object} A complete and valid state object.
     */
    function normalizeState(rawState) {
        const state = rawState && typeof rawState === "object" ? rawState : {};

        return {
            tasks: Array.isArray(state.tasks)
                ? state.tasks.map(normalizeTask)
                : [],

            currentTaskName:
                typeof state.currentTaskName === "string" &&
                state.currentTaskName.trim()
                    ? state.currentTaskName
                    : "Self Care",

            currentScore: toNumber(state.currentScore),

            mode: VALID_MODES.includes(state.mode)
                ? state.mode
                : "normal",

            focusMode: Boolean(state.focusMode),

            nextAlarm:
                typeof state.nextAlarm === "string" && state.nextAlarm
                    ? state.nextAlarm
                    : "[Time]",

            nextAlarmTimestamp: toNumber(state.nextAlarmTimestamp),

            lastResetWeek: typeof state.lastResetWeek === "number" ? state.lastResetWeek : -1,
            customMotivations: Array.isArray(state.customMotivations) && state.customMotivations.length > 0
                ? state.customMotivations.filter(m => typeof m === "string" && m.trim() !== "")
                : (typeof state.customMotivation === "string" && state.customMotivation.trim() !== ""
                    ? [state.customMotivation]
                    : ["Focus on what matters most today."]),
            automatedResetEnabled: typeof state.automatedResetEnabled === "boolean" ? state.automatedResetEnabled : true,
            colorScheme: typeof state.colorScheme === "string" ? state.colorScheme : "standard",
            timeFormat: typeof state.timeFormat === "string" ? state.timeFormat : "12h"
        };
    }

    /**
     * Generates a fresh initial state for the application.
     * Sets defaults for tracking parameters on first boot.
     * @returns {Object} The default state object.
     */
    function getDefaultState() {
        return normalizeState({
            tasks: [],
            currentTaskName: "Self Care",
            currentScore: 0,
            mode: "normal",
            focusMode: false,
            nextAlarm: "[Time]",
            nextAlarmTimestamp: 0,
            lastResetWeek: getWeekNumber(new Date()),
            customMotivations: ["Focus on what matters most today."],
            automatedResetEnabled: true,
            colorScheme: "standard",
            timeFormat: "12h"
        });
    }

    /**
     * Retrieves the current state from persistent storage.
     * This function also handles the **Weekly Reset Logic**: if a new week has started,
     * the score is reset to 0 to provide a fresh start for ADHD management.
     * @returns {Object} The current (possibly reset) state.
     */
    function getState() {
        const currentWeek = getWeekNumber(new Date());
        if (cachedState && (!cachedState.automatedResetEnabled || cachedState.lastResetWeek === currentWeek)) {
            return cachedState;
        }

        try {
            const raw = window.localStorage.getItem(STORAGE_KEY);
            let state;
            if (!raw) {
                state = getDefaultState();
            } else {
                state = normalizeState(JSON.parse(raw));
            }

            // --- WEEKLY RESET LOGIC ---
            // If automated reset is enabled and the week number has changed, clear the score.
            // Check bypasses cache so the app updates properly if it was left running
            if (state.automatedResetEnabled && state.lastResetWeek !== currentWeek) {
                state.currentScore = 0;
                state.lastResetWeek = currentWeek;
                // Immediate save to persist the reset
                window.localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
                cachedState = state;
            }

            if (cachedState && cachedState.lastResetWeek === currentWeek) {
                return cachedState;
            }

            cachedState = state;
            return cachedState;
        } catch (error) {
            console.error("TaskStore.getState failed:", error);
            cachedState = getDefaultState();
            return cachedState;
        }
    }

    /**
     * Updates the application state and persists it to localStorage.
     * Dispatches an 'adhd-task-store-change' event to notify UI components.
     * @param {Object} patch - The subset of state to update.
     * @returns {Object} The newly updated state.
     */
    function setState(patch) {
        const currentState = getState();
        const nextState = normalizeState({
            ...currentState,
            ...patch
        });

        cachedState = nextState;

        try {
            window.localStorage.setItem(
                STORAGE_KEY,
                JSON.stringify(nextState)
            );
        } catch (error) {
            console.error("TaskStore.setState failed:", error);
        }

        // Fire custom DOM updates broadcast notification.
        window.dispatchEvent(
            new CustomEvent("adhd-task-store-change", {
                detail: nextState
            })
        );

        return nextState;
    }

    /**
     * Adds a new task to the store.
     * Maps arguments from popup input forms, normalizes weights, and pushes to storage.
     * @param {Object} taskInput - The raw task details from the user form.
     * @returns {Object} The created and saved task.
     */
    function addTask(taskInput) {
        const state = getState();

        const task = normalizeTask({
            id: makeId(),
            name: taskInput.name,
            place: taskInput.place,
            date: taskInput.date,
            time: taskInput.time,
            importance: taskInput.importance,
            urgency: taskInput.urgency
        });

        state.tasks.push(task);

        setState({
            tasks: state.tasks
        });

        return task;
    }

    /**
     * Resolves the un-ordered database task array logging slot.
     * @returns {Array<Object>} The raw list of tasks from the store.
     */
    function getTasks() {
        return getState().tasks;
    }

    /**
     * Retrieves tasks sorted by their priority (score) and then chronologically.
     * Leverages our calculated score values to establish relative view importance sorting order.
     * @returns {Array<Object>} The sorted task list.
     */
    function getTasksSorted() {
        const tasks = [...getTasks()];

        tasks.sort((a, b) => {
            if (a.pinned && !b.pinned) return -1;
            if (!a.pinned && b.pinned) return 1;

            const scoreA = toNumber(a.score);
            const scoreB = toNumber(b.score);

            if (scoreB !== scoreA) {
                return scoreB - scoreA;
            }

            const dateTimeA =
                (a.date || "9999-99-99") + " " + (a.time || "99:99");

            const dateTimeB =
                (b.date || "9999-99-99") + " " + (b.time || "99:99");

            return dateTimeA.localeCompare(dateTimeB);
        });

        return tasks;
    }

    /**
     * Resets the application state for a new week.
     * Note: This function preserves the user's task list while clearing the current score.
     */
    function clearWeek() {
        const state = getState();
        setState({
            tasks: state.tasks, // Preserve tasks
            currentTaskName: "Self Care",
            currentScore: 0,
            nextAlarm: "[Time]",
            nextAlarmTimestamp: 0,
            lastResetWeek: getWeekNumber(new Date())
        });
    }

    /**
     * Sets the active task currently being focused on.
     * @param {string} name - The task name.
     * @param {number} score - The current cumulative score.
     */
    function setCurrentTask(name, score) {
        setState({
            currentTaskName: String(name || "Self Care"),
            currentScore: toNumber(score)
        });
    }

    /**
     * Updates the current Energy Mode (Burnout, Normal, Hyperfocus).
     * Modifies task display list rendering visibility matrices on layout refreshes.
     * @param {string} mode - The selected mode.
     */
    function setMode(mode) {
        setState({
            mode: VALID_MODES.includes(mode) ? mode : "normal"
        });
    }

    /**
     * Enables or disables Focus Mode (Minimalist UI).
     * @param {boolean} enabled
     */
    function setFocusMode(enabled) {
        setState({
            focusMode: Boolean(enabled)
        });
    }

    /**
     * Updates the pending alarm metadata in the store.
     * Note: This does not trigger the native alarm; use the JS bridge for that.
     * @param {string} displayText - Human readable alarm label.
     * @param {number} timestamp - The trigger time in ms.
     */
    function setNextAlarm(displayText, timestamp) {
        setState({
            nextAlarm: String(displayText || "[Time]"),
            nextAlarmTimestamp: toNumber(timestamp)
        });
    }

    /**
     * Removes a task from the store by ID.
     * @param {string} taskId
     */
    function deleteTask(taskId) {
        const state = getState();
        const index = state.tasks.findIndex(t => t.id === taskId);
        if (index > -1) {
            state.tasks.splice(index, 1);
            setState({ tasks: state.tasks });
        }
    }

    /**
     * Postpones a task by exactly one day.
     * Uses UTC normalization to ensure date arithmetic is stable across DST changes.
     * @param {string} taskId
     */
    function postponeTask(taskId) {
        const state = getState();
        const index = state.tasks.findIndex(t => t.id === taskId);
        if (index > -1) {
            const task = state.tasks[index];
            if (task.date) {
                const [y, m, d] = task.date.split('-').map(Number);
                const taskDateUtc = new Date(Date.UTC(y, m - 1, d));

                const now = new Date();
                const todayUtc = new Date(Date.UTC(now.getFullYear(), now.getMonth(), now.getDate()));

                const baseDate = taskDateUtc > todayUtc ? taskDateUtc : todayUtc;
                const nextDate = new Date(baseDate.getTime() + 86400000); // +1 day
                task.date = nextDate.toISOString().split('T')[0];
                setState({ tasks: state.tasks });
            }
        }
    }

    /**
     * Clears the pending alarm metadata from the store.
     */
    function clearAlarm() {
        setState({
            nextAlarm: "[Time]",
            nextAlarmTimestamp: 0
        });
    }

    // Expose authorized public hooks interface mappings
    return {
        storageKey: STORAGE_KEY,
        getState,
        setState,
        addTask,
        getTasks,
        getTasksSorted,
        clearWeek,
        setCurrentTask,
        setMode,
        setFocusMode,
        setNextAlarm,
        deleteTask,
        postponeTask,
        clearAlarm
    };
})();

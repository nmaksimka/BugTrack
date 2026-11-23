package io.github.nmaksimka.bugtrack.bug;

import io.github.nmaksimka.bugtrack.common.DomainException;

public class StaleBugException extends DomainException {

    public StaleBugException() {
        super("Карточку уже изменил кто-то другой — обновите страницу и повторите действие");
    }
}

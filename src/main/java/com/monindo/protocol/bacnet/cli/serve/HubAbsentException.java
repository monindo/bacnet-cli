package com.monindo.protocol.bacnet.cli.serve;

/** {@code serve} cannot start yet: no BACnet/SC hub answers. A later start can succeed with the same settings. */
public final class HubAbsentException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Makes the failure.
     *
     * @param message why there is no connection: one line
     */
    public HubAbsentException(String message) {
        super(message);
    }
}

package com.encdata.astronautics.api.astra;

public abstract class AstraScriptService extends AstraScriptInstance {
    protected AstraScriptService(String serviceName) {
        super(serviceName, serviceName, "Service");
    }

    public final String serviceName() {
        return className();
    }

    @Override
    public final void setMember(String memberName, Object value) {
        if (memberName.equals("Name") || memberName.equals("Parent")) {
            throw new IllegalArgumentException("service identity cannot be changed");
        }
        super.setMember(memberName, value);
    }
}

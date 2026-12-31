package io.github.zimbrel.qorvel.core.secret

class InMemorySecretVaultTest : SecretVaultContract() {
    override fun newVault(): SecretVault = InMemorySecretVault()
}

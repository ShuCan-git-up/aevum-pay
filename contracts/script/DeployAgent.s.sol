// SPDX-License-Identifier: MIT
pragma solidity 0.8.24;

import {Script, console2} from "forge-std/Script.sol";
import {IERC20} from "@openzeppelin/contracts/token/ERC20/IERC20.sol";
import {InvoicePayment} from "../src/InvoicePayment.sol";
import {AgentVault} from "../src/AgentVault.sol";
import {AgentVaultFactory} from "../src/AgentVaultFactory.sol";

/// @notice Deploys AgentVaultFactory and (optionally) one ready-made demo vault for VAULT_OWNER.
/// Does not touch InvoicePayment. Keys come from env only.
///   DEPLOYER_PRIVATE_KEY  INVOICE_PAYMENT  [VAULT_OWNER AGENT_ADDRESS MAX_PER_PAYMENT DAILY_CAP EXPIRY_DAYS ALLOW_MERCHANT]
contract DeployAgent is Script {
    function run() external {
        uint256 pk = vm.envUint("DEPLOYER_PRIVATE_KEY");
        InvoicePayment payment = InvoicePayment(payable(vm.envAddress("INVOICE_PAYMENT")));
        address owner = vm.envOr("VAULT_OWNER", address(0));
        vm.startBroadcast(pk);
        AgentVaultFactory factory = new AgentVaultFactory(payment);
        console2.log("AGENT_FACTORY", address(factory));
        if (owner != address(0)) {
            address merchant = vm.envOr("ALLOW_MERCHANT", address(0));
            address[] memory merchants = new address[](merchant == address(0) ? 0 : 1);
            if (merchant != address(0)) merchants[0] = merchant;
            AgentVault vault = new AgentVault(
                IERC20(address(payment.token())),
                payment,
                owner,
                vm.envAddress("AGENT_ADDRESS"),
                uint128(vm.envOr("MAX_PER_PAYMENT", uint256(20e6))),
                uint128(vm.envOr("DAILY_CAP", uint256(50e6))),
                uint64(block.timestamp + vm.envOr("EXPIRY_DAYS", uint256(30)) * 1 days),
                merchant == address(0),
                merchants
            );
            console2.log("AGENT_VAULT", address(vault));
            console2.log("VAULT_OWNER", owner);
        }
        vm.stopBroadcast();
    }
}

// SPDX-License-Identifier: MIT
pragma solidity 0.8.24;

import {IERC20} from "@openzeppelin/contracts/token/ERC20/IERC20.sol";
import {InvoicePayment} from "./InvoicePayment.sol";
import {AgentVault} from "./AgentVault.sol";

/// @notice Deploys an AgentVault owned by the caller. The UI uses this for "Create vault".
/// The owner is always msg.sender, so nobody can create a vault "for" someone else here.
contract AgentVaultFactory {
    IERC20 public immutable token;
    InvoicePayment public immutable invoicePayment;

    mapping(address owner => address[] vaults) private _vaults;

    event VaultCreated(address indexed owner, address indexed vault);

    constructor(InvoicePayment invoicePayment_) {
        invoicePayment = invoicePayment_;
        token = invoicePayment_.token();
    }

    function createVault(
        address initialAgent,
        uint128 maxPerPayment,
        uint128 dailyCap,
        uint64 expiresAt,
        bool allowAllMerchants,
        address[] calldata merchants
    ) external returns (AgentVault vault) {
        vault = new AgentVault(
            token, invoicePayment, msg.sender, initialAgent, maxPerPayment, dailyCap, expiresAt, allowAllMerchants, merchants
        );
        _vaults[msg.sender].push(address(vault));
        emit VaultCreated(msg.sender, address(vault));
    }

    function vaultsOf(address owner) external view returns (address[] memory) {
        return _vaults[owner];
    }
}
